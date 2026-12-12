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

import com.shatteredpixel.shatteredpixeldungeon.Dungeon;
import com.shatteredpixel.shatteredpixeldungeon.GamesInProgress;
import com.shatteredpixel.shatteredpixeldungeon.ShatteredPixelDungeon;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroClass;
import com.shatteredpixel.shatteredpixeldungeon.scenes.InterlevelScene;
import com.shatteredpixel.shatteredpixeldungeon.ui.ActionIndicator;
import com.shatteredpixel.shatteredpixeldungeon.utils.DungeonSeed;
import com.shatteredpixel.shatteredpixeldungeon.utils.GLog;
import com.watabou.noosa.Game;
import com.watabou.utils.Bundle;
import com.watabou.utils.Callback;

import java.io.ByteArrayInputStream;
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
		public boolean connected = true;
	}

	public final boolean host;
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

	private final ArrayList<Player> players = new ArrayList<>();
	private NetSocket socket;

	private final ConcurrentLinkedQueue<Runnable> deferred = new ConcurrentLinkedQueue<>();
	private final long[] waitingForCommandSince = new long[MAX_PLAYERS];
	private final long[] waitingForAnswerSince = new long[MAX_PLAYERS];

	public Session( boolean host, String relayUrl, String code, String name ) {
		this.host = host;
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

	public void open() {
		String base = relayUrl.trim();
		while (base.endsWith( "/" )) base = base.substring( 0, base.length() - 1 );
		String encodedName;
		try {
			encodedName = URLEncoder.encode( name, "UTF-8" );
		} catch (Exception e) {
			encodedName = "player";
		}
		String url = base + "/room/" + code + "?role=" + (host ? "host" : "guest") + "&name=" + encodedName;
		current = this;
		status = "Connecting...";
		socket = new NetSocket( url, this );
		socket.connect();
		bump();
	}

	public void close() {
		closed = true;
		if (socket != null) socket.close();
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
			send( b );
		}
		bump();
	}

	private void send( Bundle b ) {
		if (socket != null) socket.send( b.toString() );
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
			} else if (p.id == myId) {
				p.cls = myClass;
			}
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
		b.put( "ids", ids );
		b.put( "cls", cls );
		b.put( "names", names );
		send( b );
	}

	/** Host only: starts the game for everyone. */
	public void requestStart( int mode ) {
		if (!host || started) return;
		ArrayList<Player> snap = playersSnapshot();
		Multiplayer.Party party = new Multiplayer.Party();
		int n = snap.size();
		party.classes = new HeroClass[n];
		party.names = new String[n];
		party.playerIds = new int[n];
		int[] ids = new int[n];
		int[] cls = new int[n];
		for (int i = 0; i < n; i++) {
			ids[i] = snap.get( i ).id;
			cls[i] = snap.get( i ).cls;
			party.playerIds[i] = ids[i];
			party.classes[i] = HeroClass.values()[Math.max( 0, Math.min( cls[i], HeroClass.values().length - 1 ) )];
			party.names[i] = snap.get( i ).name;
			if (ids[i] == myId) party.myIndex = i;
		}
		party.seed = DungeonSeed.randomSeed();
		party.mode = mode;

		Bundle b = new Bundle();
		b.put( "t", "start" );
		b.put( "seed", party.seed );
		b.put( "mode", mode );
		b.put( "ids", ids );
		b.put( "cls", cls );
		b.put( "names", party.names );
		send( b );

		beginGame( party );
	}

	private void handleStart( Bundle b ) {
		int[] ids = b.getIntArray( "ids" );
		int[] cls = b.getIntArray( "cls" );
		String[] names = b.getStringArray( "names" );
		Multiplayer.Party party = new Multiplayer.Party();
		party.seed = b.getLong( "seed" );
		party.mode = b.getInt( "mode" );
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
		if (host) {
			Multiplayer.Party party = Multiplayer.party;
			int idx = party == null ? -1 : party.myIndex;
			decideCommand( idx, c );
		} else {
			Bundle b = new Bundle();
			b.put( "t", "cmd" );
			c.writeTo( b );
			send( b );
		}
	}

	public void sendAnswer( int value ) {
		if (host) {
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
		Bundle b = new Bundle();
		b.put( "t", "decide" );
		b.put( "kind", "cmd" );
		b.put( "p", idx );
		c.writeTo( b );
		send( b );
		deliverCommand( idx, c );
	}

	private void decideAnswer( int idx, int value ) {
		if (idx < 0) return;
		Bundle b = new Bundle();
		b.put( "t", "decide" );
		b.put( "kind", "ans" );
		b.put( "p", idx );
		b.put( "v", value );
		send( b );
		deliverAnswer( idx, value );
	}

	private void deliverCommand( final int idx, final Command c ) {
		if (!Multiplayer.active || idx >= Dungeon.heroes.size()) {
			deferred.add( new Runnable() {
				@Override
				public void run() {
					deliverCommand( idx, c );
				}
			} );
			return;
		}
		Dungeon.heroes.get( idx ).queuedCommands.add( c );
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

	/** Host only, called while a hero is waiting for its player to act. */
	public void noteWaitingForCommand( Hero h ) {
		if (!host) return;
		int idx = Multiplayer.partyIndexOf( h );
		if (idx < 0 || idx >= MAX_PLAYERS) return;
		long now = System.currentTimeMillis();
		if (waitingForCommandSince[idx] == 0) waitingForCommandSince[idx] = now;
		if (!playerConnected( idx ) || now - waitingForCommandSince[idx] > TURN_TIMEOUT_MS) {
			waitingForCommandSince[idx] = 0;
			decideCommand( idx, Command.rest( false ) );
		}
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
			decideAnswer( idx, Multiplayer.NO_ANSWER );
		}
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
		closed = true;
		if (reason.startsWith( "HTTP 404" )) {
			status = "That room code does not exist.";
		} else if (reason.startsWith( "HTTP 403" )) {
			status = "The room is full or the game already started.";
		} else if (reason.startsWith( "HTTP 409" )) {
			status = "That room code is already in use. Try again.";
		} else {
			status = "Disconnected: " + reason;
		}
		bump();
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
				myId = b.getInt( "id" );
				updatePlayersFromRelay( b.getBundleArray( "players" ) );
				synchronized (this) {
					Player me = findPlayer( myId );
					if (me != null) me.cls = myClass;
				}
				status = host ? "Room " + code + " is open. Waiting for players." : "Joined room " + code + ". Waiting for the host to start.";
				if (host) {
					broadcastLobby();
				} else {
					Bundle hello = new Bundle();
					hello.put( "t", "hello" );
					hello.put( "cls", myClass );
					send( hello );
				}
				bump();
				break;

			case "joined":
				updatePlayersFromRelay( b.getBundleArray( "players" ) );
				if (host) broadcastLobby();
				bump();
				break;

			case "left":
				synchronized (this) {
					Player p = findPlayer( b.getInt( "id" ) );
					if (p != null) {
						if (started) {
							p.connected = false;
						} else {
							players.remove( p );
						}
					}
				}
				if (host) broadcastLobby();
				bump();
				break;

			case "closed":
				closed = true;
				status = "The host left the room.";
				bump();
				if (started) {
					ShatteredPixelDungeon.runOnRenderThread( new Callback() {
						@Override
						public void call() {
							GLog.n( "The host left the room." );
						}
					} );
				}
				break;

			case "hello":
				if (host) {
					synchronized (this) {
						Player p = findPlayer( from );
						if (p != null) p.cls = b.getInt( "cls" );
					}
					broadcastLobby();
					bump();
				}
				break;

			case "lobby":
				if (!host) {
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
				if (host) decideCommand( partyIndexOfPlayer( from ), Command.readFrom( b ) );
				break;

			case "ans":
				if (host) decideAnswer( partyIndexOfPlayer( from ), b.getInt( "v" ) );
				break;

			case "decide":
				if (!host) {
					int idx = b.getInt( "p" );
					if ("cmd".equals( b.getString( "kind" ) )) {
						deliverCommand( idx, Command.readFrom( b ) );
					} else {
						deliverAnswer( idx, b.getInt( "v" ) );
					}
				}
				break;
		}
	}
}
