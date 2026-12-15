/*
 * Shattered Pixel Dungeon multiplayer fork
 * Copyright (C) 2026 contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.shatteredpixel.shatteredpixeldungeon.multiplayer;

import com.shatteredpixel.shatteredpixeldungeon.items.Item;
import com.shatteredpixel.shatteredpixeldungeon.Dungeon;
import com.shatteredpixel.shatteredpixeldungeon.GamesInProgress;
import com.shatteredpixel.shatteredpixeldungeon.ShatteredPixelDungeon;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroClass;
import com.shatteredpixel.shatteredpixeldungeon.ui.ActionIndicator;
import com.shatteredpixel.shatteredpixeldungeon.utils.DungeonSeed;
import com.watabou.noosa.Game;
import com.watabou.utils.Bundle;
import com.watabou.utils.Callback;

import com.badlogic.gdx.utils.Base64Coder;
import com.shatteredpixel.shatteredpixeldungeon.actors.Actor;
import com.shatteredpixel.shatteredpixeldungeon.scenes.InterlevelScene;
import com.shatteredpixel.shatteredpixeldungeon.utils.GLog;
import com.watabou.utils.FileUtils;
import com.watabou.utils.Random;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * One room, seen from this phone. The host phone also puts commands in order for everyone.
 */
public class Session implements NetSocket.Listener {

	public static volatile Session current;

	public static final int MAX_PLAYERS = 4;

	//how long a hero may keep everyone waiting before it automatically rests (host decides)
	private static final long TURN_TIMEOUT_MS = 12000;
	//how long a question may stay unanswered before it counts as cancelled
	private static final long ANSWER_TIMEOUT_MS = 60000;

	public static class Player {
		public int id;
		public String name = "";
		public int cls = 0;
		public String look = "";
		public boolean connected = true;
		public int team = 0;
	}

	//(can change during a game: if the host leaves, the room server picks a new one)
	public volatile boolean host;
	//player id of whoever hosts right now
	public volatile int hostPlayerId = 0;
	//this phone joined a game that was already going (or came back to it), and waits for the whole game
	public volatile boolean joiningLate = false;
	public final String code;
	public final String name;
	private final String relayUrl;

	public volatile int myId = -1;
	public volatile boolean started = false;
	public volatile boolean closed = false;
	public volatile String status = "Connecting...";
	//goes up whenever something changes, so the screen knows to redraw
	public volatile int version = 0;
	public int myClass = 0;
	public volatile int gameMode = 0;
	public volatile int deathMode = Multiplayer.DEATH_REVIVE_BOSS;
	public volatile int fightWait = Multiplayer.FIGHT_WAIT_DEFAULT;

	private final Object lock = new Object();
	//host: number of the last decision handed out. guest: number of the last one applied
	private int seq = 0;
	private int lastApplied = 0;
	private final TreeMap<Integer, Bundle> decideLog = new TreeMap<>();
	private boolean syncing = false;

	private final HashMap<Integer, Long> myHashes = new HashMap<>();
	private final HashMap<Integer, Long> hostHashes = new HashMap<>();
	private final HashMap<Integer, String> myParts = new HashMap<>();
	private final HashMap<Integer, String> hostParts = new HashMap<>();
	private final HashMap<Integer, String> myTrace = new HashMap<>();
	private final HashMap<Integer, java.util.ArrayList<String>> mySites = new HashMap<>();
	private final HashMap<Integer, String> hostTrace = new HashMap<>();
	private long lastDesyncReport = 0;

	private volatile boolean snapshotPending = false;
	private final ArrayList<Integer> snapshotTargets = new ArrayList<>();
	private int snapshotCounter = 0;
	private volatile int snapshotCounterReceived = 0;
	private final StringBuilder[] incoming = new StringBuilder[1];
	private int incomingId = -1;
	private int incomingGot = 0;
	private Bundle pendingSnapshot;

	private final ArrayList<Player> players = new ArrayList<>();
	private volatile NetSocket socket;

	private final ConcurrentLinkedQueue<Runnable> deferred = new ConcurrentLinkedQueue<>();
	private final long[] waitingForCommandSince = new long[MAX_PLAYERS];
	private final long[] waitingForAnswerSince = new long[MAX_PLAYERS];

	/** True on the phone that opened the room. Only it may kick players (not a guest who took over hosting). */
	public final boolean createdRoom;

	/** Kick buttons are for the player who opened the room, while they still host it. */
	public boolean canKick() {
		return host && createdRoom && !closed;
	}

	public Session( boolean host, String relayUrl, String code, String name ) {
		this.host = host;
		this.createdRoom = host;
		this.relayUrl = relayUrl;
		this.code = code.toUpperCase();
		this.name = name;
	}

	public static String randomCode() {
		//no 0/O/1/I so codes are easy to read out loud
		String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
		StringBuilder sb = new StringBuilder();
		java.util.Random r = new java.util.Random();
		for (int i = 0; i < 4; i++) sb.append( alphabet.charAt( r.nextInt( alphabet.length() ) ) );
		return sb.toString();
	}

	/** true when the room runs on the host's own phone (same Wi-Fi or hotspot) instead of the internet relay */
	public boolean lan = false;
	/** addresses other devices can use to reach the host in a local room */
	public java.util.ArrayList<String> lanAddresses = new java.util.ArrayList<>();

	public static Session lanHost( String name ) {
		Session s = new Session( true, "ws://127.0.0.1:" + LanRelay.PORT, "LAN", name );
		s.lan = true;
		return s;
	}

	public static Session lanGuest( String address, String name ) {
		String a = address.trim();
		if (!a.contains( ":" )) a += ":" + LanRelay.PORT;
		Session s = new Session( false, "ws://" + a, "LAN", name );
		s.lan = true;
		return s;
	}

	public void open() {
		if (lan && host) {
			try {
				LanRelay.start();
				lanAddresses = LanRelay.localAddresses();
			} catch (Exception e) {
				current = this;
				status = "Could not start a local room: " + e.getMessage();
				closed = true;
				bump();
				return;
			}
		}
		String base = relayUrl.trim();
		while (base.endsWith( "/" )) base = base.substring( 0, base.length() - 1 );
		String encodedName;
		try {
			encodedName = URLEncoder.encode( name, "UTF-8" );
		} catch (Exception e) {
			encodedName = "player";
		}
		String url = base + "/room/" + code + "?role=" + (host ? "host" : "guest") + "&name=" + encodedName;
		rejoinBase = base + "/room/" + code + "?role=guest&name=" + encodedName;
		current = this;
		status = "Connecting...";
		connectSocket( url );
		bump();
	}

	// ------------------------------------------------------------------ coming back after a dropped connection

	//address to come back to the room under our own name (the seat number is added when used)
	private String rejoinBase = null;
	//each connection gets a number; messages from an older, dropped one are ignored
	private volatile int connGen = 0;
	/** True while this phone tries to get back into the room after its connection dropped. */
	public volatile boolean reconnecting = false;
	private volatile boolean attemptDone = false;
	private volatile long lastRpongAt = 0;
	private static final long RECONNECT_FOR_MS = 30000;

	private void connectSocket( String url ) {
		final int gen = ++connGen;
		socket = new NetSocket( url, new NetSocket.Listener() {
			@Override
			public void onOpen() {
				if (gen == connGen) Session.this.onOpen();
			}

			@Override
			public void onMessage( String text ) {
				if (gen == connGen) Session.this.onMessage( text );
			}

			@Override
			public void onClose( String reason ) {
				if (gen == connGen) Session.this.onClose( reason );
			}
		} );
		socket.connect();
	}

	/** The connection is gone (or silent): the game holds still while this phone tries to get back in. */
	private void startReconnect( final String why ) {
		synchronized (this) {
			if (reconnecting || closed || solo || !started || kickedOut) return;
			reconnecting = true;
		}
		connGen++; //(whatever the old connection still says is ignored from now on)
		final NetSocket old = socket;
		if (old != null) old.close();
		Multiplayer.frozen = true;
		MpLog.add( "EVENT connection lost (" + why + "): trying to get back in" );
		ShatteredPixelDungeon.runOnRenderThread( new Callback() {
			@Override
			public void call() {
				GLog.w( "Connection lost. Reconnecting..." );
			}
		} );
		bump();
		Thread t = new Thread( new Runnable() {
			@Override
			public void run() {
				long until = System.currentTimeMillis() + RECONNECT_FOR_MS;
				int attempt = 0;
				while (reconnecting && !closed && System.currentTimeMillis() < until) {
					attempt++;
					attemptDone = false;
					MpLog.add( "EVENT reconnecting, attempt " + attempt );
					connectSocket( rejoinBase + "&rejoin=" + myId );
					long wait = System.currentTimeMillis() + 6000;
					while (reconnecting && !attemptDone && System.currentTimeMillis() < wait) {
						try { Thread.sleep( 100 ); } catch (InterruptedException e) { return; }
					}
					if (!reconnecting) return; //(back in: the welcome handled it)
					connGen++;
					if (socket != null) socket.close();
					try { Thread.sleep( 2000 ); } catch (InterruptedException e) { return; }
				}
				if (!reconnecting) return;
				reconnecting = false;
				Multiplayer.frozen = false;
				closed = true;
				status = "Disconnected: could not get back into the room.";
				MpLog.add( "EVENT could not reconnect" );
				goSolo( "connection lost" );
				ShatteredPixelDungeon.runOnRenderThread( new Callback() {
					@Override
					public void call() {
						GLog.n( "Could not reconnect. You play on alone." );
					}
				} );
				bump();
			}
		}, "mp-reconnect" );
		t.setDaemon( true );
		t.start();
	}

	/** Back in the room after a dropped connection. */
	private void handleReconnectWelcome( Bundle b ) {
		myId = b.getInt( "id" );
		if (b.contains( "host" )) hostPlayerId = b.getInt( "host" );
		updatePlayersFromRelay( b.getBundleArray( "players" ) );
		lastRpongAt = System.currentTimeMillis();
		reconnecting = false;
		attemptDone = true;
		if (hostPlayerId == myId) {
			//still the host (the room server had not noticed we were gone): carry on, and let everyone check
			//that they did not miss any decision
			host = true;
			Multiplayer.frozen = false;
			int q;
			synchronized (lock) {
				q = seq;
			}
			MpLog.add( "EVENT reconnected, still hosting (q" + q + ")" );
			Bundle r = new Bundle();
			r.put( "t", "resume" );
			r.put( "q", q );
			send( r );
			ShatteredPixelDungeon.runOnRenderThread( new Callback() {
				@Override
				public void call() {
					GLog.p( "Reconnected." );
				}
			} );
		} else {
			//somebody else hosts now (or always did): get the game as it is now
			if (host) MpLog.add( "EVENT reconnected: player " + hostPlayerId + " hosts the room now" );
			host = false;
			synchronized (lock) {
				syncing = true;
			}
			MpLog.add( "EVENT reconnected, asking the host for the game" );
			Bundle d = new Bundle();
			d.put( "t", "desync" );
			send( d );
			ShatteredPixelDungeon.runOnRenderThread( new Callback() {
				@Override
				public void call() {
					GLog.p( "Reconnected. Catching up..." );
				}
			} );
		}
		bump();
	}

	public void close() {
		closed = true;
		if (socket != null) socket.close();
		if (lan && host) LanRelay.shutdown();
		if (current == this) current = null;
		bump();
	}

	private void bump() {
		version++;
	}

	public synchronized ArrayList<Player> playersSnapshot() {
		ArrayList<Player> copy = new ArrayList<>();
		for (Player p : players) {
			Player c = new Player();
			c.id = p.id;
			c.name = p.name;
			c.cls = p.cls;
			c.look = p.look;
			c.connected = p.connected;
			copy.add( c );
		}
		return copy;
	}

	private synchronized Player findPlayer( int id ) {
		for (Player p : players) if (p.id == id) return p;
		return null;
	}

	// ------------------------------------------------------------------ lobby

	public void setMyClass( int cls ) {
		myClass = cls;
		if (host) {
			synchronized (this) {
				Player me = findPlayer( myId );
				if (me != null) me.cls = cls;
			}
			broadcastLobby();
		} else if (socket != null && myId >= 0) {
			Bundle b = new Bundle();
			b.put( "t", "hello" );
			b.put( "cls", cls );
			b.put( "look", com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroLook.mine() );
			send( b );
		}
		bump();
	}

	private void send( Bundle b ) {
		if (solo) return;
		try {
			if (socket != null) socket.send( b.toString() );
		} catch (RuntimeException e) {
			//(connection gone)
		}
	}

	/** nobody else can reach this phone any more: it decides everything itself and plays on alone */
	public volatile boolean solo = false;

	private void goSolo( String why ) {
		if (solo || !started) return;
		MpLog.add( "EVENT playing on alone: " + why );
		Multiplayer.Party party = Multiplayer.party;
		int me = party == null ? -1 : party.myIndex;
		solo = true;
		//every other hero leaves, in order, like any decision
		if (party != null) {
			for (int i = 0; i < party.playerIds.length; i++) {
				if (i != me) decideCommand( i, Command.leave() );
			}
		}
	}

	private synchronized void updatePlayersFromRelay( Bundle[] list ) {
		ArrayList<Player> updated = new ArrayList<>();
		for (Bundle pb : list) {
			Player p = new Player();
			p.id = pb.getInt( "id" );
			p.name = pb.getString( "name" );
			Player old = findPlayer( p.id );
			if (old != null) {
				p.cls = old.cls;
				p.look = old.look;
			} else if (p.id == myId) {
				p.cls = myClass;
			}
			if (p.id == myId) p.look = com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroLook.mine();
			updated.add( p );
		}
		players.clear();
		players.addAll( updated );
		Collections.sort( players, new Comparator<Player>() {
			@Override
			public int compare( Player a, Player b ) {
				return a.id - b.id;
			}
		} );
	}

	private void broadcastLobby() {
		if (!host) return;
		ArrayList<Player> snap = playersSnapshot();
		int[] ids = new int[snap.size()];
		int[] cls = new int[snap.size()];
		String[] names = new String[snap.size()];
		for (int i = 0; i < snap.size(); i++) {
			ids[i] = snap.get( i ).id;
			cls[i] = snap.get( i ).cls;
			names[i] = snap.get( i ).name;
		}
		Bundle b = new Bundle();
		b.put( "t", "lobby" );
		b.put( "gm", gameMode );
		b.put( "dm", deathMode );
		b.put( "fw", fightWait );
		b.put( "ids", ids );
		b.put( "cls", cls );
		b.put( "names", names );
		send( b );
	}

	public void cycleGameMode() {
		if (!host || started) return;
		gameMode = (gameMode + 1) % Multiplayer.MODE_NAMES.length;
		broadcastLobby();
		bump();
	}

	public void cycleDeathMode() {
		if (!host || started) return;
		deathMode = (deathMode + 1) % Multiplayer.DEATH_NAMES.length;
		broadcastLobby();
		bump();
	}

	public void cycleFightWait() {
		if (!host || started) return;
		fightWait = (fightWait + 1) % Multiplayer.FIGHT_WAIT_NAMES.length;
		broadcastLobby();
		bump();
	}

	/** Team of the player in seat i: co-op everyone together, team modes two sides, otherwise alone. */
	public static int teamFor( int mode, int seat ) {
		if (mode == Multiplayer.MODE_COOP) return 0;
		if (mode == Multiplayer.MODE_TEAM_ARENA || mode == Multiplayer.MODE_TEAM_RACE) return seat % 2;
		return seat;
	}

	/** Host only: starts the game for everyone. */
	public void requestStart() {
		if (!host || started) return;
		int mode = gameMode;
		if (mode != Multiplayer.MODE_COOP && playersSnapshot().size() < 2) {
			status = "PvP needs at least two players.";
			bump();
			return;
		}
		ArrayList<Player> snap = playersSnapshot();
		Multiplayer.Party party = new Multiplayer.Party();
		int n = snap.size();
		party.classes = new HeroClass[n];
		party.names = new String[n];
		party.looks = new String[n];
		party.playerIds = new int[n];
		int[] ids = new int[n];
		int[] cls = new int[n];
		for (int i = 0; i < n; i++) {
			ids[i] = snap.get( i ).id;
			cls[i] = snap.get( i ).cls;
			party.playerIds[i] = ids[i];
			party.classes[i] = HeroClass.values()[Math.max( 0, Math.min( cls[i], HeroClass.values().length - 1 ) )];
			party.names[i] = snap.get( i ).name;
			party.looks[i] = snap.get( i ).id == myId ? com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroLook.mine()
					: (snap.get( i ).look == null ? "" : snap.get( i ).look);
			if (ids[i] == myId) party.myIndex = i;
		}
		party.seed = DungeonSeed.randomSeed();
		party.mode = mode;
		party.deathMode = deathMode;
		party.fightWait = fightWait;
		int[] teams = new int[n];
		for (int i = 0; i < n; i++) teams[i] = teamFor( mode, i );
		party.teams = teams;

		Bundle b = new Bundle();
		b.put( "t", "start" );
		b.put( "seed", party.seed );
		b.put( "mode", mode );
		b.put( "dm", deathMode );
		b.put( "fw", fightWait );
		b.put( "teams", teams );
		b.put( "ids", ids );
		b.put( "cls", cls );
		b.put( "names", party.names );
		b.put( "looks", party.looks );
		send( b );

		beginGame( party );
	}

	private void handleStart( Bundle b ) {
		int[] ids = b.getIntArray( "ids" );
		int[] cls = b.getIntArray( "cls" );
		String[] names = b.getStringArray( "names" );
		Multiplayer.Party party = new Multiplayer.Party();
		if (b.contains( "looks" )) party.looks = b.getStringArray( "looks" );
		party.seed = b.getLong( "seed" );
		party.mode = b.getInt( "mode" );
		party.deathMode = b.getInt( "dm" );
		if (b.contains( "fw" )) party.fightWait = b.getInt( "fw" );
		party.teams = b.getIntArray( "teams" );
		party.playerIds = ids;
		party.names = names;
		party.classes = new HeroClass[ids.length];
		party.myIndex = 0;
		for (int i = 0; i < ids.length; i++) {
			party.classes[i] = HeroClass.values()[Math.max( 0, Math.min( cls[i], HeroClass.values().length - 1 ) )];
			if (ids[i] == myId) party.myIndex = i;
		}
		beginGame( party );
	}

	private void beginGame( final Multiplayer.Party party ) {
		started = true;
		status = "Starting...";
		com.watabou.utils.Random.routeRender = true;
		Multiplayer.pendingParty = party;
		bump();
		ShatteredPixelDungeon.runOnRenderThread( new Callback() {
			@Override
			public void call() {
				GamesInProgress.selectedClass = party.classes[party.myIndex];
				//a slot that does not exist, so a multiplayer run never touches a solo save
				GamesInProgress.curSlot = 99;
				Dungeon.hero = null;
				Dungeon.daily = Dungeon.dailyReplay = false;
				Dungeon.seed = party.seed;
				Dungeon.customSeedText = "";
				ActionIndicator.clearAction();
				InterlevelScene.mode = InterlevelScene.Mode.DESCEND;
				Game.switchScene( InterlevelScene.class );
			}
		} );
	}

	/** Called once all heroes exist. Runs anything that arrived too early. */
	public void onPartyReady() {
		Runnable r;
		while ((r = deferred.poll()) != null) r.run();
	}

	// ------------------------------------------------------------------ commands and answers

	public void sendCommand( Command c ) {
		if (host || solo) {
			Multiplayer.Party party = Multiplayer.party;
			int idx = party == null ? -1 : party.myIndex;
			decideCommand( idx, c );
		} else {
			Bundle b = new Bundle();
			b.put( "t", "cmd" );
			c.writeTo( b );
			txCmds++;
			MpLog.add( "tx type" + c.type + " sock" + (socket != null && socket.isOpen() ? "open" : "CLOSED") );
			send( b );
		}
	}

	/** Party chat: not part of the game, so it goes straight to everyone (through the host). */
	public void sendChat( String text ) {
		text = Multiplayer.cleanChat( text );
		if (text.isEmpty()) return;
		Multiplayer.chatShow( chatName( myId ), text, true );
		Bundle b = new Bundle();
		if (host || solo) {
			b.put( "t", "chatb" );
			b.put( "pid", myId );
			b.put( "n", chatName( myId ) );
		} else {
			b.put( "t", "chat" );
		}
		b.put( "text", text );
		send( b );
	}

	/** The name shown in the chat for a player of the room (in the lobby there are no heroes yet). */
	private String chatName( int pid ) {
		Multiplayer.Party party = Multiplayer.party;
		if (party != null && party.playerIds != null && party.names != null) {
			for (int i = 0; i < party.playerIds.length && i < party.names.length; i++) {
				if (party.playerIds[i] == pid && party.names[i] != null) return party.names[i];
			}
		}
		synchronized (this) {
			Player p = findPlayer( pid );
			if (p != null) return p.name;
		}
		return pid == myId ? name : "Someone";
	}

	public void sendAnswer( int value ) {
		if (host || solo) {
			Multiplayer.Party party = Multiplayer.party;
			int idx = party == null ? -1 : party.myIndex;
			decideAnswer( idx, value );
		} else {
			Bundle b = new Bundle();
			b.put( "t", "ans" );
			b.put( "v", value );
			send( b );
		}
	}

	/** Host: a player who lost the connection gets 40 seconds to come back; after that their hero leaves the game. */
	//players the host removed (host: their hero leaves at once; everyone: no "lost the connection" message)
	private final java.util.HashSet<Integer> kickedIds = new java.util.HashSet<>();

	/** Host only: removes a player from the room (and their hero from the game). They cannot come back. */
	public void kick( int pid ) {
		if (!canKick() || pid == myId) return;
		String name;
		synchronized (this) {
			Player p = findPlayer( pid );
			if (p == null) return;
			name = p.name;
			kickedIds.add( pid );
		}
		MpLog.add( "EVENT host removes " + name );
		//everyone hears why this player is going, before they go
		Bundle info = new Bundle();
		info.put( "t", "kickinfo" );
		info.put( "id", pid );
		info.put( "name", name );
		send( info );
		Bundle b = new Bundle();
		b.put( "t", "kick" );
		b.put( "id", pid );
		send( b );
		final String who = name;
		ShatteredPixelDungeon.runOnRenderThread( new Callback() {
			@Override
			public void call() {
				GLog.w( who + " was removed from the room." );
			}
		} );
	}

	/** True once the host removed this phone from the room. */
	public volatile boolean kickedOut = false;

	private void startLeaveTimer( final int pid ) {
		Thread leaveTimer = new Thread() {
			@Override
			public void run() {
				try {
					Thread.sleep( 40000 );
				} catch (InterruptedException e) {
					return;
				}
				synchronized (Session.this) {
					Player q = findPlayer( pid );
					if (q != null && q.connected) return;
				}
				int idx = partyIndexOfPlayer( pid );
				if (idx >= 0 && !closed && host) decideCommand( idx, Command.leave() );
			}
		};
		leaveTimer.setDaemon( true );
		leaveTimer.start();
	}

	/** The host left during the game and the room server picked this phone: from now on it decides. */
	private void becomeHost( int prevHost ) {
		int q;
		synchronized (lock) {
			host = true;
			seq = Math.max( seq, lastApplied );
			q = seq;
		}
		MpLog.add( "EVENT now hosting the room, carrying on from decision q" + q );
		//everybody checks they got every decision up to here; a phone that did not asks for the whole game
		Bundle r = new Bundle();
		r.put( "t", "resume" );
		r.put( "q", q );
		send( r );
		//the old host, and anybody else missing right now, get the usual 40 seconds to come back
		startLeaveTimer( prevHost );
		for (Player p : playersSnapshot()) {
			if (!p.connected && p.id != prevHost) startLeaveTimer( p.id );
		}
		ShatteredPixelDungeon.runOnRenderThread( new Callback() {
			@Override
			public void call() {
				GLog.p( "You are now hosting the room." );
			}
		} );
		bump();
	}

	/**
	 * Host: a player connected to a game in progress (coming back, or new). Their hero comes back or is made,
	 * as a decision on every phone, and then their phone gets the whole game.
	 */
	private final HashMap<Integer, Long> lateJoinAt = new HashMap<>();

	private void handleLateJoin( int pid, int cls, String look ) {
		Multiplayer.Party party = Multiplayer.party;
		if (party == null || !Multiplayer.active || Multiplayer.finished) return;
		//(once per connection: a second hello, e.g. a class change, must not make a second hero)
		synchronized (lateJoinAt) {
			Long at = lateJoinAt.get( pid );
			if (at != null && System.currentTimeMillis() - at < 60000) return;
			lateJoinAt.put( pid, System.currentTimeMillis() );
		}
		String pname;
		synchronized (this) {
			Player p = findPlayer( pid );
			pname = p == null ? "player" : p.name;
			if (p != null) p.cls = cls;
		}
		int idx = partyIndexOfPlayer( pid );
		if (idx < 0) {
			//a new player: only in co-op, and only while the party has room
			if (party.mode != Multiplayer.MODE_COOP || party.playerIds.length >= MAX_PLAYERS) {
				Bundle no = new Bundle();
				no.put( "t", "refused" );
				no.put( "to", pid );
				no.put( "reason", party.mode != Multiplayer.MODE_COOP
						? "This game is PvP: nobody can join once it started." : "The party is full." );
				send( no );
				return;
			}
			idx = party.playerIds.length;
		}
		MpLog.add( "EVENT player " + pid + " (" + pname + ") joins the game in progress as hero" + idx );
		decideCommand( idx, Command.join( pid, pname, cls, look ) );

		//the party as it will be once that decision is carried out
		int n = Math.max( party.playerIds.length, idx + 1 );
		int[] ids = new int[n];
		int[] clsArr = new int[n];
		String[] names = new String[n];
		int[] teams = new int[n];
		for (int i = 0; i < n; i++) {
			boolean known = i < party.playerIds.length;
			ids[i] = known ? party.playerIds[i] : pid;
			if (i == idx) ids[i] = pid;
			clsArr[i] = known ? party.classes[i].ordinal() : cls;
			names[i] = known && i != idx ? party.names[i] : pname;
			teams[i] = known && party.teams != null && i < party.teams.length ? party.teams[i] : 0;
		}
		Bundle b = new Bundle();
		b.put( "t", "late" );
		b.put( "to", pid );
		b.put( "seed", party.seed );
		b.put( "mode", party.mode );
		b.put( "dm", party.deathMode );
		b.put( "fw", party.fightWait );
		b.put( "teams", teams );
		b.put( "ids", ids );
		b.put( "cls", clsArr );
		b.put( "names", names );
		send( b );

		//and then the whole game, as soon as the game is at a quiet moment (after the decision above)
		synchronized (lock) {
			if (!snapshotTargets.contains( pid )) snapshotTargets.add( pid );
		}
		snapshotPending = true;
	}

	/** A phone that joins a game in progress: the party it is part of. The game itself comes as a snapshot. */
	private void handleLate( Bundle b ) {
		int[] ids = b.getIntArray( "ids" );
		int[] cls = b.getIntArray( "cls" );
		String[] names = b.getStringArray( "names" );
		Multiplayer.Party party = new Multiplayer.Party();
		party.seed = b.getLong( "seed" );
		party.mode = b.getInt( "mode" );
		party.deathMode = b.getInt( "dm" );
		if (b.contains( "fw" )) party.fightWait = b.getInt( "fw" );
		party.teams = b.getIntArray( "teams" );
		party.playerIds = ids;
		party.names = names;
		party.classes = new HeroClass[ids.length];
		party.myIndex = 0;
		for (int i = 0; i < ids.length; i++) {
			party.classes[i] = HeroClass.values()[Math.max( 0, Math.min( cls[i], HeroClass.values().length - 1 ) )];
			if (ids[i] == myId) party.myIndex = i;
		}
		started = true;
		status = "Loading the game in progress...";
		Multiplayer.prepareLateJoin( party );
		bump();
	}

	private int partyIndexOfPlayer( int playerId ) {
		Multiplayer.Party party = Multiplayer.party;
		if (party == null) party = Multiplayer.pendingParty;
		if (party == null) return -1;
		for (int i = 0; i < party.playerIds.length; i++) {
			if (party.playerIds[i] == playerId) return i;
		}
		return -1;
	}

	//host only: put a command in order and tell everybody
	private void decideCommand( int idx, Command c ) {
		if (idx < 0) return;
		synchronized (lock) {
			Bundle b = new Bundle();
			b.put( "t", "decide" );
			b.put( "kind", "cmd" );
			b.put( "p", idx );
			b.put( "q", ++seq );
			if (c.type != Command.CONTINUE) MpLog.add( "decide q" + seq + " hero" + idx + " type" + c.type );
			c.writeTo( b );
			send( b );
			deliverCommand( idx, c );
		}
	}

	private static void c_writeIdx( Bundle b, int idx ) {
		b.put( "pidx", idx );
	}

	private void decideAnswer( int idx, int value ) {
		if (idx < 0) return;
		synchronized (lock) {
			Bundle b = new Bundle();
			b.put( "t", "decide" );
			b.put( "kind", "ans" );
			b.put( "p", idx );
			b.put( "q", ++seq );
			b.put( "v", value );
			send( b );
			deliverAnswer( idx, value );
		}
	}

	//guest: put a decision from the host into the game (or remember it while a snapshot is loading)
	private void receiveDecision( Bundle b ) {
		synchronized (lock) {
			int q = b.getInt( "q" );
			decideLog.put( q, b );
			while (decideLog.size() > 3000) decideLog.pollFirstEntry();
			if (syncing || q <= lastApplied) return;
			lastApplied = q;
			MpLog.add( "apply q" + q + " hero" + b.getInt( "p" ) );
			applyDecision( b );
		}
	}

	private void applyDecision( Bundle b ) {
		int idx = b.getInt( "p" );
		if ("cmd".equals( b.getString( "kind" ) )) {
			deliverCommand( idx, Command.readFrom( b ) );
		} else {
			deliverAnswer( idx, b.getInt( "v" ) );
		}
	}

	private void deliverCommand( final int idx, final Command c ) {
		//(a hero joining the game does not exist yet: the game makes it when it hands this out)
		if (Multiplayer.active && c.type == Command.JOIN) {
			Multiplayer.post( idx, c );
			return;
		}
		if (!Multiplayer.active || idx >= Dungeon.heroes.size()) {
			deferred.add( new Runnable() {
				@Override
				public void run() {
					deliverCommand( idx, c );
				}
			} );
			return;
		}
		//(the game hands it to the hero at the right moment, see Multiplayer.deliverNext)
		Multiplayer.post( idx, c );
	}

	private void deliverAnswer( final int idx, final int value ) {
		if (!Multiplayer.active || idx >= Dungeon.heroes.size()) {
			deferred.add( new Runnable() {
				@Override
				public void run() {
					deliverAnswer( idx, value );
				}
			} );
			return;
		}
		if (idx < MAX_PLAYERS) waitingForAnswerSince[idx] = 0;
		Dungeon.heroes.get( idx ).promptAnswers.add( value );
	}

	private boolean playerConnected( int idx ) {
		Multiplayer.Party party = Multiplayer.party;
		if (party == null || idx < 0 || idx >= party.playerIds.length) return true;
		Player p = findPlayer( party.playerIds[idx] );
		return p == null || p.connected;
	}

	/**
	 * Host only, called while a hero is waiting for its player to act.
	 * An idle hero must not hold everybody up while another hero has things to do, so then the host
	 * decides that the idle hero lets a few turns pass. (When nobody has anything to do, the game just waits.)
	 */
	public void noteWaitingForCommand( Hero h ) {
		if (!host) return;
		int idx = Multiplayer.partyIndexOf( h );
		if (idx < 0) return;
		//nothing moves on once the run is over
		if (Multiplayer.finished) return;
		if (MpClocks.on()) {
			//with separate clocks an idle hero only holds up the teammates in the same fight; they wait for it like
			//in the normal game, unless its player stays away for a long time
			if (idx >= MAX_PLAYERS || !MpClocks.sharesClock( idx )) {
				if (idx < MAX_PLAYERS) waitingForCommandSince[idx] = 0;
				return;
			}
			//(only while a teammate in the same fight has something to do: two idle heroes just wait)
			boolean teammateWaits = false;
			for (int j = 0; j < Dungeon.heroes.size() && j < MAX_PLAYERS; j++) {
				if (j == idx || !MpClocks.sameClock( idx, j )) continue;
				Hero o = Dungeon.heroes.get( j );
				if (o.isAlive() && !o.mpDead && (o.curAction != null || o.resting || hasRealCommand( o ))) {
					teammateWaits = true;
					break;
				}
			}
			long limit = Multiplayer.fightWaitMs();
			if (!teammateWaits || limit <= 0) {
				waitingForCommandSince[idx] = 0;
				return;
			}
			long now = System.currentTimeMillis();
			if (waitingForCommandSince[idx] == 0) waitingForCommandSince[idx] = now;
			if (now - waitingForCommandSince[idx] < limit) return;
			waitingForCommandSince[idx] = now;
			passCount++;
			MpLog.add( "EVENT hero" + idx + " kept the fight waiting for " + (limit / 1000) + "s: it lets a turn pass" );
			decideCommand( idx, Command.pass() );
			return;
		}
		//a hero in a fight is waited for, like in the normal game: the world must not carry on hitting
		//them while somebody else walks. (Only if they stay away for a long time do we move on without them.)
		if (idx < MAX_PLAYERS && h.mpInCombat()) {
			long now = System.currentTimeMillis();
			if (waitingForCommandSince[idx] == 0) waitingForCommandSince[idx] = now;
			if (now - waitingForCommandSince[idx] < 20000) return;
			waitingForCommandSince[idx] = now;
			passCount++;
			decideCommand( idx, Command.pass() );
			return;
		}
		boolean othersBusy = false;
		for (Hero o : Dungeon.heroes) {
			if (o != h && o.isAlive() && !o.mpDead
					&& (o.curAction != null || o.resting || hasRealCommand(o))) {
				othersBusy = true;
				break;
			}
		}
		if (!othersBusy) return;
		//a few at once, so that we do not have to wait for the network on every single turn
		passCount += 3;
		for (int i = 0; i < 3; i++) decideCommand( idx, Command.pass() );
	}

	//queued passes do not count: otherwise two idle heroes keep each other busy and time runs away
	private static boolean hasRealCommand( Hero o ) {
		for (Command c : o.queuedCommands) if (c.type != Command.PASS) return true;
		return false;
	}

	/** Host only: a walking or resting hero needs the go-ahead for its next step. */
	public void noteNeedsContinue( Hero h ) {
		if (!(host || solo) || Multiplayer.finished) return;
		int idx = Multiplayer.partyIndexOf( h );
		if (idx < 0) return;
		//one go-ahead per step
		if (h.mpContAsked == h.mpConsumed) return;
		h.mpContAsked = h.mpConsumed;
		decideCommand( idx, Command.cont() );
	}

	public void noteCommandConsumed( Hero h ) {
		int idx = Multiplayer.partyIndexOf( h );
		if (idx >= 0 && idx < MAX_PLAYERS) waitingForCommandSince[idx] = 0;
	}

	/** Host only, called while a hero is waiting for an answer to a question. */
	public void noteWaitingForAnswer( Hero h ) {
		if (!host) return;
		int idx = Multiplayer.partyIndexOf( h );
		if (idx < 0 || idx >= MAX_PLAYERS) return;
		long now = System.currentTimeMillis();
		if (waitingForAnswerSince[idx] == 0) waitingForAnswerSince[idx] = now;
		if (!playerConnected( idx ) || now - waitingForAnswerSince[idx] > ANSWER_TIMEOUT_MS) {
			waitingForAnswerSince[idx] = 0;
			MpLog.add( "EVENT no answer from player " + idx + " to question " + h.mpPromptSeq
					+ (playerConnected( idx ) ? " for 60s" : " (not connected)") + ", cancelling it" );
			decideAnswer( idx, Multiplayer.packAnswer( h.mpPromptSeq, Multiplayer.NO_ANSWER ) );
		}
	}

	public String debugInfo() {
		String relay = relayRttMs > 0 ? " relay" + relayRttMs + "ms" + (relayColo.isEmpty() ? "" : "@" + relayColo) : "";
		return (host ? "H seq" + seq + " rx" + rxCmds + " ps" + passCount + " dr" + droppedCmds : "G tx" + txCmds + " ap" + lastApplied + (syncing ? " SYNC" : "") + " rtt" + rttMs + "ms") + relay;
	}

	//time to the room server and back (online rooms only), and where the room server is
	private volatile long relayRttMs = 0;
	private volatile String relayColo = "";
	private long lastRelayPingAt = 0;
	private long lastRelayLogAt = 0;

	/** Every few seconds: measures the trip to the room server alone (the rest of the delay is the host's side). */
	private void relayPing( long now ) {
		if (lan || closed || reconnecting) return;
		//the room server answers every few seconds: if it went quiet, the connection is dead even if the phone
		//has not noticed yet (this happens when a phone changes networks)
		if (started && lastRpongAt > 0 && now - lastRpongAt > 12000) {
			startReconnect( "no answer from the room server" );
			return;
		}
		if (now - lastRelayPingAt < 3000) return;
		lastRelayPingAt = now;
		Bundle pb = new Bundle();
		pb.put( "t", "rping" );
		pb.put( "ts", now );
		send( pb );
		if (now - lastRelayLogAt > 30000 && relayRttMs > 0) {
			lastRelayLogAt = now;
			MpLog.add( "EVENT network: to the room server and back " + relayRttMs + "ms"
					+ (relayColo.isEmpty() ? "" : " (server at " + relayColo + ")")
					+ (host ? "" : ", to the host and back " + rttMs + "ms") );
		}
	}

	private int wdCounter = -1;
	private int wdApplied = -1;
	private long wdCounterAt = 0;
	private long wdAppliedAt = 0;

	/**
	 * Guest only, called every frame by the screen. If the host keeps sending decisions but this phone does not
	 * carry any out, the game here is stuck, so ask the host for a fresh copy.
	 */
	private volatile long rttMs = 0;
	private volatile int rxCmds = 0, passCount = 0, droppedCmds = 0, txCmds = 0;
	private long lastPingAt = 0;

	public void watchdog() {
		if (started && !closed && !reconnecting) relayPing( System.currentTimeMillis() );
		if (host || !started || syncing || closed || reconnecting) return;
		long now = System.currentTimeMillis();
		if (now - lastPingAt > 2000) {
			lastPingAt = now;
			Bundle pb = new Bundle();
			pb.put( "t", "ping" );
			pb.put( "ts", now );
			send( pb );
		}
		if (Multiplayer.cmdCounter != wdCounter) {
			wdCounter = Multiplayer.cmdCounter;
			wdCounterAt = now;
		}
		int applied = lastApplied;
		if (applied != wdApplied) {
			wdApplied = applied;
			wdAppliedAt = now;
		}
		//stuck = decisions came in, and then nothing at all was carried out for 7 seconds
		//(a long quiet wait before that is normal, so the age of the last carried-out command does not matter)
		if (wdAppliedAt > wdCounterAt && now - wdAppliedAt > 7000 && now - lastDesyncReport > 15000) {
			MpLog.add( "WATCHDOG: stuck, asking for a snapshot\n        state: " + Multiplayer.debugText()
					+ "\n        game thread at:" + com.shatteredpixel.shatteredpixeldungeon.scenes.GameScene.actorThreadStack() );
			lastDesyncReport = now;
			Bundle b = new Bundle();
			b.put( "t", "desync" );
			send( b );
			GLog.w( "This phone seems stuck. Repairing..." );
		}
	}

	// ------------------------------------------------------------------ checking that phones agree

	private static void trim( HashMap<Integer, Long> map ) {
		if (map.size() > 60) {
			int smallest = Integer.MAX_VALUE;
			for (int k : map.keySet()) smallest = Math.min( smallest, k );
			map.remove( smallest );
		}
	}

	/** Called on the actor thread every few commands with a fingerprint of the game. */
	public void noteHash( int n, long hash ) {
		final String parts = Multiplayer.hashParts();
		MpLog.add( "hash n" + n + " " + parts );
		final String tr = Multiplayer.takeTrace();
		if (host) {
			Bundle b = new Bundle();
			b.put( "t", "hash" );
			b.put( "n", n );
			//(as text: the online room server reads messages as JavaScript, whose numbers only keep 53 bits,
			//so a 64-bit fingerprint sent as a number arrived changed and every check failed)
			b.put( "hx", Long.toHexString( hash ) );
			b.put( "p", parts );
			b.put( "tr", tr );
			send( b );
		} else {
			synchronized (lock) {
				myHashes.put( n, hash );
				myParts.put( n, parts );
				myTrace.put( n, tr );
				mySites.put( n, Multiplayer.lastTakenSites );
				if (mySites.size() > 12) mySites.clear();
				if (myTrace.size() > 12) myTrace.clear();
				trim( myHashes );
				compareHash( n );
			}
		}
	}

	//guest only, called with the lock held
	private void compareHash( int n ) {
		Long mine = myHashes.get( n );
		Long theirs = hostHashes.get( n );
		if (mine == null || theirs == null || syncing) return;
		myHashes.remove( n );
		hostHashes.remove( n );
		if (!mine.equals( theirs )) {
			MpLog.add( "HASH MISMATCH at n" + n + "\n        mine: " + myParts.get( n ) + "\n        host: " + hostParts.get( n )
					+ "\n        trace: " + Multiplayer.compareTraces( myTrace.get( n ), hostTrace.get( n ), mySites.get( n ) ) );
			long now = System.currentTimeMillis();
			if (now - lastDesyncReport > 15000) {
				lastDesyncReport = now;
				Bundle b = new Bundle();
				b.put( "t", "desync" );
				send( b );
				ShatteredPixelDungeon.runOnRenderThread( new Callback() {
					@Override
					public void call() {
						GLog.w( "This phone fell out of step with the host. Repairing..." );
					}
				} );
			}
		}
	}

	/**
	 * Host only, called on the actor thread when a hero is waiting for input and nothing else is going on.
	 * If a phone asked for it, the whole game is sent to it.
	 */
	public void snapshotPoint() {
		if (!host || !snapshotPending) return;
		snapshotPending = false;
		try {
			sendSnapshot();
		} catch (Exception e) {
			ShatteredPixelDungeon.reportException( e );
		}
	}

	private void sendSnapshot() throws Exception {
		ArrayList<Integer> targets;
		synchronized (lock) {
			targets = new ArrayList<>( snapshotTargets );
			snapshotTargets.clear();
		}
		if (targets.isEmpty()) return;

		int slot = GamesInProgress.curSlot;
		Dungeon.saveGame( slot );
		Dungeon.saveLevel( slot );
		Bundle env = new Bundle();
		env.put( "game", FileUtils.bundleFromFile( GamesInProgress.gameFile( slot ) ) );
		env.put( "level", FileUtils.bundleFromFile( GamesInProgress.depthFile( slot, Dungeon.depth, Dungeon.branch ) ) );
		env.put( "rng", Random.baseState() );
		env.put( "n", Multiplayer.cmdCounter );
		env.put( "tb", Multiplayer.timeBase );
		env.put( "gt", Multiplayer.timeBase + com.shatteredpixel.shatteredpixeldungeon.actors.Actor.now() );
		env.put( "gn", com.shatteredpixel.shatteredpixeldungeon.actors.Actor.now() );
		com.shatteredpixel.shatteredpixeldungeon.actors.Actor.mpStoreTimes( env );
		Multiplayer.storeStairsVote( env );
		//(saving hands out ids to actors that had none yet, after the game file noted the next id)
		env.put( "nid", com.shatteredpixel.shatteredpixeldungeon.actors.Actor.peekNextID() );

		//what is still waiting in the queues of every hero
		synchronized (lock) {
			env.put( "q", seq );
			//decided, but not handed to a hero yet
			ArrayList<String> ib = new ArrayList<>();
			for (Multiplayer.Pending p : Multiplayer.inbox) {
				Bundle cb = new Bundle();
				c_writeIdx( cb, p.idx );
				p.c.writeTo( cb );
				ib.add( cb.toString() );
			}
			env.put( "ib", ib.toArray( new String[0] ) );
			for (int i = 0; i < Dungeon.heroes.size(); i++) {
				Hero h = Dungeon.heroes.get( i );
				ArrayList<String> cmds = new ArrayList<>();
				for (Command c : h.queuedCommands) {
					Bundle cb = new Bundle();
					c.writeTo( cb );
					cmds.add( cb.toString() );
				}
				env.put( "c" + i, cmds.toArray( new String[0] ) );
				int[] answers = new int[h.promptAnswers.size()];
				int k = 0;
				for (Integer a : h.promptAnswers) answers[k++] = a;
				env.put( "a" + i, answers );
				env.put( "ps" + i, h.mpPromptSeq );
				h.mpSaveState( env, "h" + i );
			}
		}

		byte[] raw = env.toString().getBytes( StandardCharsets.UTF_8 );
		ByteArrayOutputStream bos = new ByteArrayOutputStream();
		GZIPOutputStream gz = new GZIPOutputStream( bos );
		gz.write( raw );
		gz.close();
		String text = new String( Base64Coder.encode( bos.toByteArray() ) );

		final int CHUNK = 100000;
		int total = (text.length() + CHUNK - 1) / CHUNK;
		int id = ++snapshotCounter;
		Multiplayer.epoch = id;
		Multiplayer.resetHashClock();
		MpLog.add( "SNAPSHOT sent id" + id + " q" + seq + " n" + Multiplayer.cmdCounter + " now" + com.shatteredpixel.shatteredpixeldungeon.actors.Actor.now() );
		for (int target : targets) {
			for (int i = 0; i < total; i++) {
				Bundle m = new Bundle();
				m.put( "t", "snap" );
				m.put( "to", target );
				m.put( "id", id );
				m.put( "i", i );
				m.put( "n", total );
				m.put( "d", text.substring( i * CHUNK, Math.min( text.length(), (i + 1) * CHUNK ) ) );
				send( m );
			}
		}
	}

	private void receiveSnapshotChunk( Bundle b ) {
		int id = b.getInt( "id" );
		int total = b.getInt( "n" );
		if (id != incomingId) {
			incomingId = id;
			incomingGot = 0;
			incoming[0] = new StringBuilder();
		}
		//chunks arrive in order over one connection
		incoming[0].append( b.getString( "d" ) );
		incomingGot++;
		if (incomingGot == total) {
			snapshotCounterReceived = id;
			final String all = incoming[0].toString();
			incoming[0] = null;
			incomingId = -1;
			new Thread( new Runnable() {
				@Override
				public void run() {
					try {
						loadSnapshot( all );
					} catch (Exception e) {
						ShatteredPixelDungeon.reportException( e );
						synchronized (lock) {
							syncing = false;
						}
						Multiplayer.restoring = false;
						Multiplayer.frozen = false;
					}
				}
			} ).start();
		}
	}

	private String[] savedQuick = null;

	private void loadSnapshot( String all ) throws Exception {
		//the snapshot comes from the host's phone and holds the host's quickslots; remember ours
		savedQuick = new String[com.shatteredpixel.shatteredpixeldungeon.QuickSlot.SIZE];
		for (int i = 0; i < savedQuick.length; i++) {
			Item it = Dungeon.quickslot.getItem( i );
			savedQuick[i] = it == null ? null : it.getClass().getName();
		}
		byte[] gz = Base64Coder.decode( all );
		GZIPInputStream in = new GZIPInputStream( new ByteArrayInputStream( gz ) );
		ByteArrayOutputStream bos = new ByteArrayOutputStream();
		byte[] buf = new byte[8192];
		int r;
		while ((r = in.read( buf )) > 0) bos.write( buf, 0, r );
		Bundle env = Bundle.read( new ByteArrayInputStream( bos.toByteArray() ) );

		synchronized (lock) {
			syncing = true;
		}
		Multiplayer.restoring = true;
		Multiplayer.frozen = true;
		//let the actor thread come to a stop
		Thread.sleep( 400 );

		int slot = GamesInProgress.curSlot;
		Bundle game = env.getBundle( "game" );
		FileUtils.bundleToFile( GamesInProgress.gameFile( slot ), game );
		FileUtils.bundleToFile( GamesInProgress.depthFile( slot, game.getInt( "depth" ), game.getInt( "branch" ) ), env.getBundle( "level" ) );
		pendingSnapshot = env;

		ShatteredPixelDungeon.runOnRenderThread( new Callback() {
			@Override
			public void call() {
				InterlevelScene.mode = InterlevelScene.Mode.MP_RESYNC;
				Game.switchScene( InterlevelScene.class );
			}
		} );
	}

	/** Called when the snapshot is in place (on the loading thread, before the game continues). */
	public void afterRestore() {
		Bundle env = pendingSnapshot;
		pendingSnapshot = null;
		if (env == null) return;
		//every actor's turn time, and the clock itself, exactly as on the host
		com.shatteredpixel.shatteredpixeldungeon.actors.Actor.mpRestoreTimes( env );
		//questions and item actions in flight belonged to the game that was just replaced
		Multiplayer.localPromptSeq = -1;
		Multiplayer.pendingExec = false;
		//game time must read the same as on the host: absolute host time minus this phone's own clock
		Multiplayer.timeBase = env.getFloat( "gt" ) - env.getFloat( "gn" );
		if (savedQuick != null && Dungeon.hero != null) {
			Dungeon.quickslot.reset();
			boolean[] used = new boolean[savedQuick.length];
			for (int slot = 0; slot < savedQuick.length; slot++) {
				if (savedQuick[slot] == null) continue;
				for (Item it : Dungeon.hero.belongings) {
					if (it.getClass().getName().equals( savedQuick[slot] ) && Dungeon.quickslot.getSlot( it ) < 0) {
						Dungeon.quickslot.setSlot( slot, it );
						break;
					}
				}
			}
			savedQuick = null;
		}
		Random.setBaseState( env.getLong( "rng" ) );
		if (env.contains( "nid" )) com.shatteredpixel.shatteredpixeldungeon.actors.Actor.setNextID( env.getInt( "nid" ) );
		Multiplayer.epoch = snapshotCounterReceived;
		Multiplayer.resetHashClock();
		MpLog.add( "RESTORED q" + env.getInt( "q" ) + " n" + env.getInt( "n" ) + " now" + com.shatteredpixel.shatteredpixeldungeon.actors.Actor.now() );
		Multiplayer.cmdCounter = env.getInt( "n" );
		Multiplayer.offers.clear();
		Multiplayer.restoreStairsVote( env );
		synchronized (lock) {
			myHashes.clear();
			hostHashes.clear();
			myParts.clear();
			hostParts.clear();
			myTrace.clear();
			hostTrace.clear();
			for (int i = 0; i < Dungeon.heroes.size(); i++) {
				Hero h = Dungeon.heroes.get( i );
				String[] cmds = env.getStringArray( "c" + i );
				if (cmds != null) {
					for (String s : cmds) {
						try {
							h.queuedCommands.add( Command.readFrom( Bundle.read( new ByteArrayInputStream( s.getBytes( StandardCharsets.UTF_8 ) ) ) ) );
						} catch (Exception ignored) {
						}
					}
				}
				if (env.contains( "ps" + i )) h.mpPromptSeq = env.getInt( "ps" + i );
				h.mpRestoreState( env, "h" + i );
				int[] answers = env.getIntArray( "a" + i );
				if (answers != null) {
					for (int a : answers) h.promptAnswers.add( a );
				}
			}
			Multiplayer.clearInbox();
			String[] ib = env.getStringArray( "ib" );
			if (ib != null) {
				for (String s : ib) {
					try {
						Bundle cb = Bundle.read( new ByteArrayInputStream( s.getBytes( StandardCharsets.UTF_8 ) ) );
						Multiplayer.post( cb.getInt( "pidx" ), Command.readFrom( cb ) );
					} catch (Exception ignored) {
					}
				}
			}
			int q = env.getInt( "q" );
			lastApplied = q;
			//decisions that were already on their way when the host took the snapshot
			for (java.util.Map.Entry<Integer, Bundle> e : decideLog.tailMap( q, false ).entrySet()) {
				lastApplied = e.getKey();
				applyDecision( e.getValue() );
			}
			syncing = false;
		}
		final boolean wasLate = joiningLate;
		joiningLate = false;
		ShatteredPixelDungeon.runOnRenderThread( new Callback() {
			@Override
			public void call() {
				GLog.p( wasLate ? "You joined the game." : "Back in step with the host." );
			}
		} );
	}

	// ------------------------------------------------------------------ network events

	@Override
	public void onOpen() {
		status = host ? "Connected. Waiting for the server..." : "Connected. Joining...";
		bump();
	}

	@Override
	public void onClose( String reason ) {
		if (closed) return;
		if (reconnecting) {
			//(an attempt to get back in failed: the reconnect loop tries again)
			attemptDone = true;
			return;
		}
		//during a game a dropped connection is not the end: try to get back in first
		if (started && !kickedOut && !solo && !reason.startsWith( "HTTP" ) && rejoinBase != null && myId >= 0) {
			startReconnect( reason );
			return;
		}
		closed = true;
		if (reason.startsWith( "HTTP 404" )) {
			status = "That room code does not exist.";
		} else if (reason.startsWith( "HTTP 403" ) && reason.contains( "removed" )) {
			status = "The host removed you from this room.";
		} else if (reason.startsWith( "HTTP 403" )) {
			status = "The room is full or the game already started.";
		} else if (reason.startsWith( "HTTP 409" )) {
			status = "That room code is already in use. Try again.";
		} else {
			status = "Disconnected: " + reason;
		}
		bump();
		//nobody can be reached any more (and there is no rejoining yet): play on alone
		if (started) goSolo( "connection lost" );
		if (started) {
			final String msg = status;
			ShatteredPixelDungeon.runOnRenderThread( new Callback() {
				@Override
				public void call() {
					GLog.n( msg );
				}
			} );
		}
	}

	@Override
	public void onMessage( String text ) {
		Bundle b;
		try {
			b = Bundle.read( new ByteArrayInputStream( text.getBytes( StandardCharsets.UTF_8 ) ) );
		} catch (Exception e) {
			return;
		}
		String t = b.getString( "t" );
		int from = b.contains( "from" ) ? b.getInt( "from" ) : -1;

		switch (t) {
			case "welcome":
				if (reconnecting) {
					handleReconnectWelcome( b );
					break;
				}
				myId = b.getInt( "id" );
				if (b.contains( "host" )) hostPlayerId = b.getInt( "host" );
				if (!host && b.getBoolean( "started" )) {
					//a game is going on: wait for the host to send it (decisions arriving meanwhile are kept for later)
					joiningLate = true;
					synchronized (lock) {
						syncing = true;
					}
					MpLog.add( "EVENT joining a game in progress as player " + myId );
				}
				updatePlayersFromRelay( b.getBundleArray( "players" ) );
				synchronized (this) {
					Player me = findPlayer( myId );
					if (me != null) me.cls = myClass;
				}
				status = host ? "Room " + code + " is open. Waiting for players."
						: joiningLate ? "Joining the game in progress in room " + code + "..."
						: "Joined room " + code + ". Waiting for the host to start.";
				if (host) {
					broadcastLobby();
				} else {
					Bundle hello = new Bundle();
					hello.put( "t", "hello" );
					hello.put( "cls", myClass );
					hello.put( "look", com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroLook.mine() );
					send( hello );
				}
				bump();
				break;

			case "joined":
				updatePlayersFromRelay( b.getBundleArray( "players" ) );
				if (host && !started) broadcastLobby();
				bump();
				break;

			case "left":
				synchronized (this) {
					Player p = findPlayer( b.getInt( "id" ) );
					if (p != null) {
						if (started && kickedIds.contains( p.id )) {
							//removed by the host: the hero leaves straight away
							p.connected = false;
							MpLog.add( "EVENT player removed: " + p.name );
							int idx = partyIndexOfPlayer( p.id );
							if (host && idx >= 0 && !closed) decideCommand( idx, Command.leave() );
						} else if (started) {
							p.connected = false;
							final String who = p.name;
							MpLog.add( "EVENT player left: " + who );
							if (host) startLeaveTimer( p.id );
							ShatteredPixelDungeon.runOnRenderThread( new Callback() {
								@Override
								public void call() {
									GLog.n( who + " lost the connection. If they are not back within 40 seconds, their hero leaves the game." );
								}
							} );
						} else {
							players.remove( p );
						}
					}
				}
				if (host) broadcastLobby();
				bump();
				break;

			case "host":
				hostPlayerId = b.getInt( "id" );
				if (hostPlayerId == myId && !host && started) {
					becomeHost( b.getInt( "prev" ) );
				} else if (started) {
					final String hn = b.getString( "name" );
					ShatteredPixelDungeon.runOnRenderThread( new Callback() {
						@Override
						public void call() {
							GLog.i( hn + " is now hosting the room." );
						}
					} );
				}
				break;

			case "resume":
				if (!host && started && !joiningLate) {
					int q = b.getInt( "q" );
					boolean behind;
					synchronized (lock) {
						behind = lastApplied != q && !syncing;
					}
					if (behind) {
						MpLog.add( "EVENT new host is at q" + q + ", this phone at q" + lastApplied + ": asking for the whole game" );
						Bundle d = new Bundle();
						d.put( "t", "desync" );
						send( d );
					}
				}
				break;

			case "late":
				if (!host && joiningLate) handleLate( b );
				break;

			case "refused":
				if (!host) {
					status = b.getString( "reason" );
					closed = true;
					bump();
					if (socket != null) socket.close();
				}
				break;

			case "kickinfo":
				if (!host) {
					synchronized (this) {
						kickedIds.add( b.getInt( "id" ) );
					}
					final String kn = b.getString( "name" );
					if (b.getInt( "id" ) != myId) {
						ShatteredPixelDungeon.runOnRenderThread( new Callback() {
							@Override
							public void call() {
								GLog.w( kn + " was removed from the room by the host." );
							}
						} );
					}
				}
				break;

			case "kicked":
				//the host removed this phone: the game ends here (it does not go on alone)
				closed = true;
				kickedOut = true;
				status = "The host removed you from the room.";
				MpLog.add( "EVENT removed from the room by the host" );
				bump();
				if (started) Multiplayer.removedByHost();
				break;

			case "closed":
				closed = true;
				status = "The host left the room.";
				bump();
				if (started) goSolo( "the host left" );
				if (started) {
					ShatteredPixelDungeon.runOnRenderThread( new Callback() {
						@Override
						public void call() {
							GLog.n( "The host left the room." );
						}
					} );
				}
				break;

			case "ping":
				if (host) {
					Bundle pong = new Bundle();
					pong.put( "t", "pong" );
					pong.put( "to", from );
					pong.put( "ts", b.getLong( "ts" ) );
					send( pong );
				}
				break;

			case "rpong":
				{
					lastRpongAt = System.currentTimeMillis();
					long d = System.currentTimeMillis() - b.getLong( "ts" );
					relayRttMs = relayRttMs == 0 ? d : (relayRttMs * 3 + d) / 4;
					if (b.contains( "colo" )) relayColo = b.getString( "colo" );
				}
				break;

			case "pong":
				if (!host) {
					long d = System.currentTimeMillis() - b.getLong( "ts" );
					rttMs = rttMs == 0 ? d : (rttMs * 3 + d) / 4;
				}
				break;

			case "hello":
				if (host && started) {
					handleLateJoin( from, b.getInt( "cls" ), b.contains( "look" ) ? b.getString( "look" ) : "" );
					break;
				}
				if (host) {
					synchronized (this) {
						Player p = findPlayer( from );
						if (p != null) {
							p.cls = b.getInt( "cls" );
							if (b.contains( "look" )) p.look = b.getString( "look" );
						}
					}
					broadcastLobby();
					bump();
				}
				break;

			case "lobby":
				if (!host) {
					gameMode = b.getInt( "gm" );
					deathMode = b.getInt( "dm" );
					if (b.contains( "fw" )) fightWait = b.getInt( "fw" );
					int[] ids = b.getIntArray( "ids" );
					int[] cls = b.getIntArray( "cls" );
					String[] names = b.getStringArray( "names" );
					synchronized (this) {
						players.clear();
						for (int i = 0; i < ids.length; i++) {
							Player p = new Player();
							p.id = ids[i];
							p.cls = cls[i];
							p.name = names[i];
							players.add( p );
						}
					}
					bump();
				}
				break;

			case "start":
				if (!host) handleStart( b );
				break;

			case "cmd":
				if (host) {
					int who = partyIndexOfPlayer( from );
					if (who < 0) droppedCmds++; else rxCmds++;
					MpLog.add( "rx from player" + who );
					decideCommand( who, Command.readFrom( b ) );
				}
				break;

			case "ans":
				if (host) decideAnswer( partyIndexOfPlayer( from ), b.getInt( "v" ) );
				break;

			case "chat":
				if (host) {
					String tx = Multiplayer.cleanChat( b.getString( "text" ) );
					if (tx.isEmpty()) break;
					String who = chatName( from );
					Multiplayer.chatShow( who, tx, false );
					Bundle o = new Bundle();
					o.put( "t", "chatb" );
					o.put( "pid", from );
					o.put( "n", who );
					o.put( "text", tx );
					send( o );
				}
				break;

			case "chatb":
				if (!host) {
					if (b.contains( "pid" ) && b.getInt( "pid" ) == myId) break; //(our own line, already shown)
					String who = b.contains( "n" ) ? b.getString( "n" ) : "Someone";
					Multiplayer.chatShow( who, b.getString( "text" ), false );
				}
				break;

			case "decide":
				if (!host) receiveDecision( b );
				break;

			case "hash":
				if (!host) {
					synchronized (lock) {
						long hh;
						if (b.contains( "hx" )) {
							try {
								hh = new java.math.BigInteger( b.getString( "hx" ), 16 ).longValue();
							} catch (Exception e) {
								hh = 0;
							}
						} else {
							hh = b.getLong( "h" );
						}
						hostHashes.put( b.getInt( "n" ), hh );
						if (b.contains( "p" )) hostParts.put( b.getInt( "n" ), b.getString( "p" ) );
						if (b.contains( "tr" )) {
							hostTrace.put( b.getInt( "n" ), b.getString( "tr" ) );
							if (hostTrace.size() > 12) hostTrace.clear();
						}
						compareHash( b.getInt( "n" ) );
						trim( hostHashes );
					}
				}
				break;

			case "desync":
				if (host) {
					MpLog.add( "desync request from player" + from );
					synchronized (lock) {
						if (!snapshotTargets.contains( from )) snapshotTargets.add( from );
					}
					snapshotPending = true;
				}
				break;

			case "snap":
				if (!host) receiveSnapshotChunk( b );
				break;
		}
	}
}
