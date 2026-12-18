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

import com.shatteredpixel.shatteredpixeldungeon.Badges;
import com.shatteredpixel.shatteredpixeldungeon.Dungeon;
import com.shatteredpixel.shatteredpixeldungeon.QuickSlot;
import com.shatteredpixel.shatteredpixeldungeon.ShatteredPixelDungeon;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroClass;
import com.shatteredpixel.shatteredpixeldungeon.items.Item;
import com.shatteredpixel.shatteredpixeldungeon.scenes.CellSelector;
import com.shatteredpixel.shatteredpixeldungeon.scenes.GameScene;
import com.shatteredpixel.shatteredpixeldungeon.ui.Window;
import com.shatteredpixel.shatteredpixeldungeon.windows.WndBag;
import com.shatteredpixel.shatteredpixeldungeon.windows.WndOptions;
import com.watabou.utils.Callback;

import java.util.ArrayList;
import java.util.concurrent.TimeUnit;

/**
 * Glue between the game and the network.
 *
 * Everything a player does (tap, rest, use an item) becomes a Command. Commands go to the host,
 * the host puts them in order and sends them to everyone, and every phone puts each command in the
 * queue of the hero it belongs to. A hero takes its next command whenever it is waiting for input,
 * so all phones run exactly the same game.
 *
 * Some item actions ask a question half way (pick a target cell, pick an item, choose an option).
 * Those answers travel the same way, as "answers" in a queue per hero.
 */
public class Multiplayer {

	/** true while a multiplayer game is running on this phone */
	public static volatile boolean active = false;

	/** this phone's index in the party (0 = host) */
	public static volatile int myPlayerId = 0;

	public static final int NO_ANSWER = Integer.MIN_VALUE;

	public static class Party {
		public HeroClass[] classes;
		public String[] names;
		public int[] playerIds;
		public int myIndex;
		public long seed;
		public int mode;
		public int deathMode;
		public int[] teams;
		/** each player's own character (HeroLook codes; empty: the class's own sprite) */
		public String[] looks;
		/** how long a fight waits for an idle teammate (index into FIGHT_WAIT_SECONDS) */
		public int fightWait = FIGHT_WAIT_DEFAULT;
	}

	//how long heroes who share a clock wait for an idle teammate before it lets a turn pass (0 = no limit)
	public static final int[] FIGHT_WAIT_SECONDS = { 5, 8, 15, 30, 0 };
	public static final String[] FIGHT_WAIT_NAMES = { "5 seconds", "8 seconds", "15 seconds", "30 seconds", "No limit" };
	public static final int FIGHT_WAIT_DEFAULT = 1;

	/**
	 * How fast this phone plays animations: 1 normally, more when decisions from the host pile up here
	 * (a guest that fell behind, after a network hiccup for example).
	 */
	public static float catchUpSpeed() {
		Session s = Session.current;
		if (!active || s == null || s.host || finished) return 1f;
		int backlog = inbox.size();
		for (Hero h : Dungeon.heroes) backlog += h.queuedCommands.size();
		if (backlog <= 2) return 1f;
		return Math.min( 3f, 1f + 0.4f * (backlog - 2) );
	}

	/** Milliseconds a fight waits for an idle teammate, or 0 for no limit. */
	public static long fightWaitMs() {
		int i = party != null ? party.fightWait : FIGHT_WAIT_DEFAULT;
		if (i < 0 || i >= FIGHT_WAIT_SECONDS.length) i = FIGHT_WAIT_DEFAULT;
		return FIGHT_WAIT_SECONDS[i] * 1000L;
	}

	public static final int MODE_COOP = 0;
	public static final int MODE_ARENA = 1;      //everyone for themselves, small arena
	public static final int MODE_RACE = 2;       //everyone for themselves, in the dungeon
	public static final int MODE_TEAM_ARENA = 3;
	public static final int MODE_TEAM_RACE = 4;
	public static final String[] MODE_NAMES = {
			"Co-op", "PvP arena (free for all)", "PvP dungeon race", "Team arena", "Team dungeon race" };

	public static final int DEATH_REVIVE = 0;    //dead heroes watch and come back on the next floor
	public static final int DEATH_SPECTATE = 1;  //dead heroes watch until the run ends
	public static final int DEATH_ENDS = 2;      //the run ends when anyone dies
	public static final int DEATH_REVIVE_BOSS = 3; //dead heroes watch and come back after each boss (floors 5, 10, 15 ...)
	public static final String[] DEATH_NAMES = {
			"Revive on next floor", "Spectate until the end", "Run ends if anyone dies", "Revive before each boss (every 5 floors)" };

	//a dungeon race is won by taking the stairs down on this floor
	public static final int RACE_DEPTH = 4;

	/** true once the run is over (somebody won, or everybody lost) */
	public static volatile boolean finished = false;
	/** true while a snapshot from the host is being loaded */
	public static volatile boolean restoring = false;
	/** true while the actor thread must stand still (a snapshot is being loaded) */
	public static volatile boolean frozen = false;

	/** counts commands carried out, the same on every phone */
	public static int cmdCounter = 0;
	private static final int HASH_EVERY = 20;

	//set when the host presses start; consumed when the new run is created
	public static volatile Party pendingParty = null;
	public static volatile Party party = null;

	//the hero whose command is being carried out on this (actor) thread right now
	private static final ThreadLocal<Hero> replaying = new ThreadLocal<>();

	/**
	 * Heroes that take their actions from their command queue instead of from the screen.
	 * That is every hero we do not control, and, in a multiplayer game, our own hero too
	 * (its commands come back to us through the host so that all phones apply the same ones).
	 */
	public static boolean takesQueuedActions( Hero hero ){
		return active || hero != Dungeon.hero;
	}

	// ------------------------------------------------------------------ setting up a run

	/** Creates every hero of the party, in player order, with the starting kit of its class. */
	public static void rngStage( String what ) {
		if (!active && pendingParty == null && party == null) return;
		MpLog.add( "EVENT rng " + what + " " + Long.toHexString( com.watabou.utils.Random.baseState() & 0xFFFFFFL ) );
	}

	public static void setupParty() {
		Party p = pendingParty;
		pendingParty = null;
		party = p;

		Badges.reset();
		Dungeon.quickslot.reset();
		Dungeon.heroes = new ArrayList<>();

		//everything that is random during play must come out the same on every phone
		com.watabou.utils.Random.seedBase( p.seed + 7919L );
		rngStage( "after seed" );
		//challenges come from the party's size (see autoChallenges), not from a setting of this phone
		Dungeon.challenges = autoChallenges( p.classes.length, p.seed );

		Thread prevThread = Dungeon.simThread;
		Hero prevHero = Dungeon.simHero;
		try {
			for (int i = 0; i < p.classes.length; i++) {
				Hero h = new Hero();
				if (i == p.myIndex) {
					Dungeon.hero = h;
				} else {
					h.remoteQuickslot = new QuickSlot();
				}
				h.live();
				if (p.looks != null && i < p.looks.length && p.looks[i] != null) h.mpLook = p.looks[i];
				//run the setup as if it were this hero's turn, so starting items go into its pack
				Dungeon.simThread = Thread.currentThread();
				Dungeon.simHero = h;
				p.classes[i].initHero( h );
				Dungeon.heroes.add( h );
			}
		} finally {
			Dungeon.simHero = prevHero;
			Dungeon.simThread = prevThread;
		}

		rngStage( "after heroes" );
		myPlayerId = p.myIndex;
		timeBase = 0;
		finished = false;
		restoring = false;
		frozen = false;
		cmdCounter = 0;
		offers.clear();
		nextOfferId = 1;
		for (int i = 0; i < Dungeon.heroes.size(); i++) {
			Dungeon.heroes.get( i ).mpTeam = p.teams != null && i < p.teams.length ? p.teams[i] : 0;
		}
		active = true;

		Session s = Session.current;
		if (s != null) s.onPartyReady();
	}

	public static void end() {
		clearInbox();
		com.watabou.utils.Random.routeRender = false;
		active = false;
		finished = false;
		restoring = false;
		frozen = false;
		party = null;
		pendingParty = null;
		Dungeon.heroes = new ArrayList<>();
		Session s = Session.current;
		Session.current = null;
		if (s != null) s.close();
	}

	public static int partyIndexOf( Hero h ) {
		return Dungeon.heroes.indexOf( h );
	}

	// ------------------------------------------------------------------ screen -> commands

	private static void submit( Command c ) {
		MpLog.add( "submit type" + c.type + " cell" + c.cell + (finished ? " REFUSED finished" : "") + (Dungeon.hero != null && Dungeon.hero.mpDead ? " REFUSED dead" : "") );
		if (finished || (Dungeon.hero != null && (Dungeon.hero.mpDead || Dungeon.hero.mpFell))) return;
		Session s = Session.current;
		if (s != null) s.sendCommand( c );
	}

	/** From the alchemy window: brew ("b:idx:idx/recipe") or turn an item into energy ("e:idx/1 for one, /0 for all"). */
	public static void alchemy( String spec ) {
		if (!active) return;
		submit( Command.alchemy( spec ) );
	}

	private static boolean nearAlchemyPot( Hero h ) {
		if (Dungeon.level == null) return false;
		for (int n : com.watabou.utils.PathFinder.NEIGHBOURS9) {
			int cell = h.pos + n;
			if (cell >= 0 && cell < Dungeon.level.length()
					&& Dungeon.level.map[cell] == com.shatteredpixel.shatteredpixeldungeon.levels.Terrain.ALCHEMY) return true;
		}
		return false;
	}

	private static boolean wholeStack( Item it ) {
		return it instanceof com.shatteredpixel.shatteredpixeldungeon.items.LiquidMetal
				|| it instanceof com.shatteredpixel.shatteredpixeldungeon.items.weapon.missiles.MissileWeapon;
	}

	private static void giveBack( Hero hero, ArrayList<Item> items ) {
		for (Item i : items) {
			if (i.quantity() > 0 && !i.collect()) Dungeon.level.drop( i, hero.pos );
		}
	}

	private static com.shatteredpixel.shatteredpixeldungeon.items.artifacts.AlchemistsToolkit alchemyKit( Hero hero, char source ) {
		if (source == 'k') {
			com.shatteredpixel.shatteredpixeldungeon.items.artifacts.AlchemistsToolkit tk =
					hero.belongings.getItem( com.shatteredpixel.shatteredpixeldungeon.items.artifacts.AlchemistsToolkit.class );
			return tk != null && tk.isEquipped( hero ) ? tk : null;
		}
		if (source == 't') return hero.mpTrinityKit;
		return null;
	}

	/** Can this hero do alchemy this way right now? (the same check on every phone) */
	public static boolean alchemyAllowed( Hero hero, char source ) {
		if (source == 'p') return nearAlchemyPot( hero );
		com.shatteredpixel.shatteredpixeldungeon.items.artifacts.AlchemistsToolkit tk = alchemyKit( hero, source );
		if (tk == null) return false;
		if (source == 'k') {
			return !tk.cursed && tk.mpWarmedUp()
					&& hero.buff( com.shatteredpixel.shatteredpixeldungeon.actors.buffs.MagicImmune.class ) == null;
		}
		return true;
	}

	/** Energy stored in the toolkit used for this alchemy (added to the party's energy). */
	public static int alchemyKitEnergy( Hero hero, char source ) {
		com.shatteredpixel.shatteredpixeldungeon.items.artifacts.AlchemistsToolkit tk = alchemyKit( hero, source );
		return tk == null ? 0 : tk.availableEnergy();
	}

	/** Shows the alchemy window to this hero's player (only on their phone). */
	public static void openAlchemy( final Hero hero, final char source ) {
		if (!hero.isLocalHero()) return;
		postPlain( new Callback() {
			@Override
			public void call() {
				GameScene.show( new com.shatteredpixel.shatteredpixeldungeon.windows.WndMpAlchemy( hero, source ) );
			}
		} );
	}

	// ------------------------------------------------------------------ joining a game in progress

	/** A phone that joins a game in progress: the party it plays in. Its game comes as a snapshot after this. */
	public static void prepareLateJoin( Party p ) {
		party = p;
		pendingParty = null;
		Badges.reset();
		Dungeon.quickslot.reset();
		Dungeon.heroes = new ArrayList<>();
		Dungeon.daily = Dungeon.dailyReplay = false;
		Dungeon.seed = p.seed;
		Dungeon.customSeedText = "";
		Dungeon.challenges = autoChallenges( p.classes.length, p.seed );
		com.shatteredpixel.shatteredpixeldungeon.GamesInProgress.curSlot = 99;
		com.shatteredpixel.shatteredpixeldungeon.GamesInProgress.selectedClass = p.classes[p.myIndex];
		com.watabou.utils.Random.seedBase( p.seed + 7919L );
		com.watabou.utils.Random.routeRender = true;
		myPlayerId = p.myIndex;
		timeBase = 0;
		finished = false;
		cmdCounter = 0;
		offers.clear();
		clearInbox();
		active = true;
	}

	private static int freeCellNear( int pos ) {
		if (pos < 0) return -1;
		for (int n : com.watabou.utils.PathFinder.NEIGHBOURS8) {
			int c = pos + n;
			if (c >= 0 && c < Dungeon.level.length() && Dungeon.level.passable[c] && !Dungeon.level.avoid[c]
					&& com.shatteredpixel.shatteredpixeldungeon.actors.Actor.findChar( c ) == null) return c;
		}
		return -1;
	}

	/** Somewhere to put a hero that (re)joins: next to a teammate, or at the entrance. */
	private static int arrivalCell( Hero arriving ) {
		for (Hero o : Dungeon.heroes) {
			if (o == arriving || !o.isAlive() || o.mpDead || o.mpFell || o.mpLeft) continue;
			int c = freeCellNear( o.pos );
			if (c >= 0) return c;
		}
		int e = Dungeon.level.entrance();
		int c = com.shatteredpixel.shatteredpixeldungeon.actors.Actor.findChar( e ) == null ? e : freeCellNear( e );
		return c >= 0 ? c : e;
	}

	/** Carried out on every phone, at the same moment: a player joins the game in progress, or comes back. */
	private static void applyJoin( int idx, Command c ) {
		Party p = party;
		if (p == null || Dungeon.level == null) return;
		String[] parts = c.action == null ? new String[0] : c.action.split( "\n" );
		String pname = parts.length > 0 ? parts[0] : "player";
		int cls = 0;
		try {
			if (parts.length > 1) cls = Integer.parseInt( parts[1] );
		} catch (NumberFormatException ignored) {
		}
		String look = parts.length > 2 ? parts[2] : "";
		int pid = c.itemIndex;

		if (idx < Dungeon.heroes.size()) {
			//someone comes back to their own hero
			Hero h = Dungeon.heroes.get( idx );
			int[] ids = p.playerIds.clone();
			if (idx < ids.length) ids[idx] = pid;
			p.playerIds = ids;
			if (!h.mpLeft) {
				MpLog.add( "EVENT hero" + idx + "'s player reconnected" );
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.i( nameOf( h ) + " reconnected." );
				return;
			}
			h.mpLeft = false;
			if (!h.mpLeftAlive) {
				MpLog.add( "EVENT hero" + idx + "'s player is back, the hero is still down" );
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.i( nameOf( h ) + " is back, and watches until their hero is revived." );
				return;
			}
			h.mpDead = false;
			h.mpFell = false;
			h.HP = Math.max( 1, Math.min( h.mpLeftHP, h.HT ) );
			h.curAction = null;
			h.resting = false;
			h.pos = arrivalCell( h );
			com.shatteredpixel.shatteredpixeldungeon.actors.Actor.add( h );
			h.mpReactivateItems();
			GameScene.mpAddHeroSprite( h );
			MpLog.add( "EVENT hero" + idx + " is back @" + h.pos );
			com.shatteredpixel.shatteredpixeldungeon.utils.GLog.p( nameOf( h ) + " is back in the game." );
			return;
		}
		if (idx != Dungeon.heroes.size()) {
			MpLog.add( "EVENT join for seat " + idx + " skipped: the party has " + Dungeon.heroes.size() );
			return;
		}

		//a new player: a new hero, at the level of the weakest teammate, next to the party
		HeroClass hc = HeroClass.values()[Math.max( 0, Math.min( cls, HeroClass.values().length - 1 ) )];
		HeroClass[] classes = java.util.Arrays.copyOf( p.classes, idx + 1 );
		classes[idx] = hc;
		String[] names = java.util.Arrays.copyOf( p.names, idx + 1 );
		names[idx] = pname;
		int[] ids = java.util.Arrays.copyOf( p.playerIds, idx + 1 );
		ids[idx] = pid;
		int[] teams = p.teams == null ? new int[idx + 1] : java.util.Arrays.copyOf( p.teams, idx + 1 );
		p.classes = classes;
		p.names = names;
		p.playerIds = ids;
		p.teams = teams;

		int level = Integer.MAX_VALUE;
		for (Hero o : Dungeon.heroes) level = Math.min( level, o.lvl );
		if (level == Integer.MAX_VALUE) level = 1;

		Hero h = new Hero();
		h.remoteQuickslot = new QuickSlot();
		h.live();
		h.mpLook = look;
		Thread prevThread = Dungeon.simThread;
		Hero prevHero = Dungeon.simHero;
		try {
			Dungeon.simThread = Thread.currentThread();
			Dungeon.simHero = h;
			hc.initHero( h );
		} finally {
			Dungeon.simHero = prevHero;
			Dungeon.simThread = prevThread;
		}
		h.lvl = Math.max( 1, level );
		h.updateHT( true );
		h.HP = h.HT;
		h.mpTeam = 0;
		Dungeon.heroes.add( h );
		h.pos = arrivalCell( h );
		h.viewDistance = Dungeon.level.viewDistance;
		com.shatteredpixel.shatteredpixeldungeon.actors.Actor.add( h );
		GameScene.mpAddHeroSprite( h );
		MpLog.add( "EVENT new hero" + idx + " (" + pname + ", " + hc.name() + ", level " + h.lvl + ") @" + h.pos );
		com.shatteredpixel.shatteredpixeldungeon.utils.GLog.p( pname + " joined the party!" );
	}

	/** Carried out on every phone: everything is checked again here, the window only made the request. */
	private static void applyAlchemy( Hero hero, Command c ) {
		String full = c.action;
		if (full == null || full.length() < 4 || full.charAt( 1 ) != '|') return;
		char source = full.charAt( 0 );
		String spec = full.substring( 2 );
		if (!alchemyAllowed( hero, source )) {
			MpLog.add( "EVENT hero" + partyIndexOf( hero ) + " tried alchemy (" + source + ") without a pot or toolkit" );
			return;
		}
		com.shatteredpixel.shatteredpixeldungeon.items.artifacts.AlchemistsToolkit kit = alchemyKit( hero, source );
		Hero prevMsg = personalBegin( hero );
		try {
			if (spec.startsWith( "e:" )) {
				String[] p = spec.substring( 2 ).split( "/" );
				Item it = itemAt( hero, Integer.parseInt( p[0] ) );
				boolean one = p.length > 1 && "1".equals( p[1] );
				if (it == null || it.isEquipped( hero ) || it.energyVal() <= 0) return;
				Item part = (one && it.quantity() > 1) ? it.detach( hero.belongings.backpack ) : it.detachAll( hero.belongings.backpack );
				if (part == null) return;
				int gain = part.energyVal();
				Dungeon.energy += gain;
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.p( "You turned " + part.name() + " into " + gain + " energy." );
				return;
			}
			if (!spec.startsWith( "b" )) return;
			String body = spec.substring( 1 );
			int slash = body.lastIndexOf( '/' );
			if (slash < 0) return;
			int recipeIdx = Integer.parseInt( body.substring( slash + 1 ) );
			ArrayList<Item> refs = new ArrayList<>();
			for (String s : body.substring( 0, slash ).split( ":" )) {
				if (s.isEmpty()) continue;
				Item it = itemAt( hero, Integer.parseInt( s ) );
				if (it == null || it.isEquipped( hero )) return;
				refs.add( it );
			}
			if (refs.isEmpty() || refs.size() > 3) return;
			for (Item it : refs) {
				int uses = 0;
				for (Item o : refs) if (o == it) uses++;
				if (wholeStack( it ) ? uses > 1 : uses > it.quantity()) return;
			}
			ArrayList<Item> ing = new ArrayList<>();
			for (Item it : refs) {
				Item part = wholeStack( it ) ? it.detachAll( hero.belongings.backpack ) : it.detach( hero.belongings.backpack );
				if (part == null) {
					giveBack( hero, ing );
					return;
				}
				ing.add( part );
			}
			java.util.ArrayList<com.shatteredpixel.shatteredpixeldungeon.items.Recipe> recipes =
					com.shatteredpixel.shatteredpixeldungeon.items.Recipe.findRecipes( ing );
			if (recipeIdx < 0 || recipeIdx >= recipes.size()) {
				giveBack( hero, ing );
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( "Nothing can be made from these." );
				return;
			}
			com.shatteredpixel.shatteredpixeldungeon.items.Recipe r = recipes.get( recipeIdx );
			int cost = r.cost( ing );
			if (cost > Dungeon.energy + (kit == null ? 0 : kit.availableEnergy())) {
				giveBack( hero, ing );
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( "Not enough energy." );
				return;
			}
			//the toolkit's own energy goes first
			if (kit != null) cost = kit.consumeEnergy( cost );
			Dungeon.energy -= cost;
			Item result = r.brew( ing );
			if (result != null) {
				String name = result.name();
				if (!result.collect()) Dungeon.level.drop( result, hero.pos );
				com.shatteredpixel.shatteredpixeldungeon.Statistics.itemsCrafted++;
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.p( "You made: " + name );
			}
			giveBack( hero, ing );
		} catch (NumberFormatException e) {
			MpLog.add( "EVENT bad alchemy request " + spec );
		} finally {
			personalEnd( prevMsg );
		}
	}

	public static boolean handle( int cell ) {
		if (!active) return Dungeon.hero.handle( cell );
		if (cell == -1) return false;
		submit( Command.handle( cell ) );
		return true;
	}

	public static void rest( boolean fullRest ) {
		if (!active) {
			Dungeon.hero.rest( fullRest );
		} else {
			submit( Command.rest( fullRest ) );
		}
	}

	public static boolean search( boolean intentional ) {
		if (!active) return Dungeon.hero.search( intentional );
		submit( Command.search( intentional ) );
		return true;
	}

	/** action == null means the item's default action */
	public static void useItem( Item item, String action ) {
		if (!active) {
			if (action == null) {
				item.execute( Dungeon.hero );
			} else {
				item.execute( Dungeon.hero, action );
			}
			return;
		}
		String a = action != null ? action : item.defaultAction();
		if (a == null) return;
		int index = itemIndex( Dungeon.hero, item );
		if (index < 0) return;
		//the question this action may ask comes back after a round trip to the host: a tap on the map in the
		//meantime is the answer to it, not a command to walk there
		//(only for actions that ask for a target; eating or drinking never needs a tap on the map)
		//one item action at a time: while the last one has not come back from the host, more presses would only
		//pile up commands (and their questions) that get answered in the wrong order
		long nowMs = System.currentTimeMillis();
		if (pendingExec && nowMs - pendingExecSince < 10000) {
			com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( "Still waiting for your last action..." );
			return;
		}
		pendingExec = true;
		pendingExecSince = nowMs;
		//(any item that aims at something: wands, bows, thrown weapons and stones, spells, aimed artifacts...)
		boolean asksForTarget = "THROW".equals( a ) || "ZAP".equals( a ) || "CAST".equals( a ) || "SHOOT".equals( a )
				|| (item.usesTargeting && a.equals( item.defaultAction() ));
		execPendingUntil = asksForTarget ? System.currentTimeMillis() + 1500 : 0;
		earlyCell = -1;
		submit( Command.exec( index, a ) );
	}

	public static volatile long execPendingUntil = 0;
	public static volatile boolean pendingExec = false;
	public static volatile long pendingExecSince = 0;
	public static volatile int earlyCell = -1;

	/** Called for a tap on the map while no question is on screen. Returns true if the tap was kept for the coming question. */
	public static boolean holdTapForQuestion( int cell ) {
		if (!active || System.currentTimeMillis() > execPendingUntil) return false;
		earlyCell = cell;
		return true;
	}

	public static int itemIndex( Hero hero, Item item ) {
		int i = 0;
		for (Item it : hero.belongings) {
			if (it == item) return i;
			i++;
		}
		return -1;
	}

	public static Item itemAt( Hero hero, int index ) {
		if (index < 0) return null;
		int i = 0;
		for (Item it : hero.belongings) {
			if (i++ == index) return it;
		}
		return null;
	}

	// ------------------------------------------------------------------ commands -> game

	/** Carries out a command for a hero. Called on the actor thread when the hero is waiting for input. */
	public static void apply( Hero hero, Command c ) {
		replaying.set( hero );
		try {
			switch (c.type) {
				case Command.HANDLE:
					hero.handle( c.cell );
					break;
				case Command.REST:
					hero.rest( c.flag );
					break;
				case Command.SEARCH:
					hero.search( c.flag );
					break;
				case Command.EXEC:
					Item item = itemAt( hero, c.itemIndex );
					if (item != null && c.action != null && !c.action.isEmpty()) {
						//(what using an item tells its user is for that player's screen)
						Hero prevMsg = personalBegin( hero );
						try {
							item.execute( hero, c.action );
						} finally {
							personalEnd( prevMsg );
						}
					}
					break;
				case Command.VOTE:
					stairsAnswer( hero, c.cell, c.flag );
					break;
				case Command.ALCHEMY:
					applyAlchemy( hero, c );
					break;
				case Command.CONTINUE:
					//(handled by the hero itself: carry on with the walk or rest)
					break;
				case Command.PASS:
					hero.spendAndNext( com.shatteredpixel.shatteredpixeldungeon.actors.Actor.TICK );
					break;
				case Command.OFFER:
					makeOffer( hero, c );
					break;
				case Command.REPLY:
					answerOffer( hero, c );
					break;
				case Command.UI:
					applyUi( hero, c );
					break;
				case Command.LEAVE:
					heroLeaves( hero );
					break;
				case Command.TALENT:
					try {
						com.shatteredpixel.shatteredpixeldungeon.actors.hero.Talent t =
								com.shatteredpixel.shatteredpixeldungeon.actors.hero.Talent.valueOf( c.action );
						if (c.cell >= 1 && c.cell <= 4 && hero.talentPointsAvailable( c.cell ) > 0
								&& hero.pointsInTalent( t ) < t.maxPoints()) {
							hero.upgradeTalent( t );
						}
					} catch (IllegalArgumentException e) {
						MpLog.add( "EVENT unknown talent " + c.action );
					}
					break;
			}
		} catch (RuntimeException e) {
			//a window built from game code (not yet adapted to multiplayer) cannot be made off the screen thread;
			//it fails the same way on every phone, so skip it instead of crashing the game
			if (e.getMessage() == null || !e.getMessage().contains( "actor thread" )) throw e;
			StackTraceElement[] st = e.getStackTrace();
			String where = "";
			for (StackTraceElement el : st) {
				if (el.getClassName().contains( ".windows." ) || el.getClassName().contains( ".items." )
						|| el.getClassName().contains( ".actors." )) {
					where = el.getClassName().substring( el.getClassName().lastIndexOf( '.' ) + 1 ) + "." + el.getMethodName();
					break;
				}
			}
			MpLog.add( "EVENT skipped a window opened by " + where + " (not adapted to multiplayer yet)" );
		} finally {
			replaying.set( null );
		}
	}

	// ------------------------------------------------------------------ questions asked half way through an action

	private static Hero promptingHero() {
		if (!active) return null;
		return replaying.get();
	}

	/** An answer travels as (number of the question, value), so a late or repeated answer cannot be mistaken for the next one. */
	public static int packAnswer( int seq, int value ) {
		return (seq << 16) | (value == NO_ANSWER || value < 0 || value > 0xFFFE ? 0xFFFF : value);
	}

	//the question this phone's player has to answer right now, and what shows it on screen
	public static volatile int localPromptSeq = -1;
	public static volatile long localPromptAt = 0;
	public static volatile Object localPromptUi = null;

	private static void notePrompt( int seq ) {
		localPromptUi = null;
		localPromptAt = System.currentTimeMillis();
		localPromptSeq = seq;
	}

	/**
	 * Screen thread, every frame. If the question this player must answer is no longer on screen (another
	 * window or list replaced it, it was closed some other way), cancel it now instead of leaving everybody
	 * waiting for the host's one-minute timeout.
	 */
	public static void checkPromptOnScreen() {
		int seq = localPromptSeq;
		if (seq < 0) return;
		Object ui = localPromptUi;
		if (ui == null || System.currentTimeMillis() - localPromptAt < 2000) return;
		if (GameScene.promptOnScreen( ui )) return;
		localPromptSeq = -1;
		MpLog.add( "EVENT question " + seq + " left the screen without an answer (" + ui.getClass().getSimpleName() + "), cancelling it" );
		sendAnswer( NO_ANSWER, seq );
	}

	public static void sendAnswer( int value, int seq ) {
		if (seq == localPromptSeq) localPromptSeq = -1;
		Session s = Session.current;
		if (s != null) s.sendAnswer( packAnswer( seq, value ) );
	}

	/** Waits (on the actor thread) for the next answer from this hero's player. */
	/** what the game thread is waiting for right now (shown in the log header), or null */
	public static volatile String waitReason = null;
	public static volatile long waitSince = 0;

	public static void setWait( String reason ) {
		waitReason = reason;
		waitSince = System.currentTimeMillis();
	}

	public static int awaitAnswer( Hero h ) {
		int seq = h.mpPromptSeq;
		setWait( "answer from hero" + partyIndexOf( h ) + " to question " + seq );
		try {
			return awaitAnswerInner( h, seq );
		} finally {
			long w = System.currentTimeMillis() - waitSince;
			if (w > 10000) MpLog.add( "EVENT waited " + (w / 1000) + "s for " + waitReason );
			waitReason = null;
		}
	}

	private static int awaitAnswerInner( Hero h, int seq ) {
		while (active) {
			try {
				Integer v = h.promptAnswers.poll( 200, TimeUnit.MILLISECONDS );
				if (v != null) {
					if ((v >>> 16) < seq) {
						//an answer to an older question that was already settled
						MpLog.add( "dropped stale answer to question " + (v >>> 16) + " (now " + seq + ")" );
						continue;
					}
					int low = v & 0xFFFF;
					return low == 0xFFFF ? NO_ANSWER : low;
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return NO_ANSWER;
			}
			Session s = Session.current;
			if (s != null) s.noteWaitingForAnswer( h );
		}
		return NO_ANSWER;
	}

	/** Called by GameScene.selectCell. Returns true if the question was handled here. */
	public static boolean interceptCell( final CellSelector.Listener listener ) {
		//with separate clocks a question no longer stops the game: it is answered by a command (interceptCellAsync)
		if (MpClocks.on()) return false;
		final Hero h = promptingHero();
		if (h == null) return false;
		final int seq = ++h.mpPromptSeq;

		if (h.isLocalHero()) {
			notePrompt( seq );
			postPlain( new Callback() {
				@Override
				public void call() {
					CellSelector.Listener prompt = new CellSelector.Listener() {
						private boolean answered = false;
						@Override
						public void onSelect( Integer cell ) {
							//(after a tap the screen puts the normal tap handler back, which "cancels" this one too)
							if (answered) return;
							answered = true;
							sendAnswer( cell == null ? NO_ANSWER : cell, seq );
						}

						@Override
						public String prompt() {
							return listener.prompt();
						}
					};
					GameScene.selectCell( prompt );
					if (localPromptSeq == seq) localPromptUi = prompt;
					//the player already tapped the target while the question was on its way
					int early = earlyCell;
					earlyCell = -1;
					execPendingUntil = 0;
					if (early >= 0) GameScene.handleCell( early );
				}
			} );
		}

		int answer = awaitAnswer( h );
		if (answer == NO_ANSWER && h.isLocalHero()) closePromptsOnScreen();
		listener.onSelect( answer == NO_ANSWER ? null : answer );
		return true;
	}

	/** Called by GameScene.selectItem. Returns true if the question was handled here. */
	public static boolean interceptItem( final WndBag.ItemSelector listener ) {
		if (MpClocks.on()) return false;
		final Hero h = promptingHero();
		if (h == null) return false;
		final int seq = ++h.mpPromptSeq;

		if (h.isLocalHero()) {
			notePrompt( seq );
			postPlain( new Callback() {
				@Override
				public void call() {
					WndBag.ItemSelector prompt = new WndBag.ItemSelector() {
						@Override
						public String textPrompt() {
							return listener.textPrompt();
						}

						@Override
						public Class<? extends com.shatteredpixel.shatteredpixeldungeon.items.bags.Bag> preferredBag() {
							return listener.preferredBag();
						}

						@Override
						public boolean hideAfterSelecting() {
							return listener.hideAfterSelecting();
						}

						@Override
						public boolean itemSelectable( Item item ) {
							return listener.itemSelectable( item );
						}

						@Override
						public void onSelect( Item item ) {
							sendAnswer( item == null ? NO_ANSWER : itemIndex( h, item ), seq );
						}
					};
					GameScene.selectItem( prompt );
					if (localPromptSeq == seq) localPromptUi = prompt;
				}
			} );
		}

		int answer = awaitAnswer( h );
		if (answer == NO_ANSWER && h.isLocalHero()) closePromptsOnScreen();
		listener.onSelect( answer == NO_ANSWER ? null : itemAt( h, answer ) );
		return true;
	}

	/** Called by GameScene.show. Returns true if the window must not be shown the normal way. */
	public static boolean interceptWindow( Window wnd ) {
		if (!active) return false;
		//already numbered on the game thread, now being put on screen by the screen thread
		if (wnd.mpOwner != null) return false;
		final Hero h = promptingHero();

		if (h != null && wnd instanceof WndOptions && !MpClocks.on()) {
			final WndOptions options = (WndOptions) wnd;
			options.mpSeq = ++h.mpPromptSeq;
			if (h.isLocalHero()) {
				options.mpPending = true;
				final int seq = options.mpSeq;
				notePrompt( seq );
				postPlain( new Callback() {
					@Override
					public void call() {
						GameScene.show( options );
						if (localPromptSeq == seq) localPromptUi = options;
					}
				} );
			} else {
				//another player's question: never on this screen, and it must not catch taps here
				options.active = false;
				options.visible = false;
			}
			int answer = awaitAnswer( h );
			if (answer == NO_ANSWER) {
				options.mpPending = false;
				postPlain( new Callback() {
					@Override
					public void call() {
						options.hide();
					}
				} );
			} else {
				options.mpSelect( answer );
			}
			return true;
		}

		//item lists are handled through their selector (interceptItem / interceptItemAsync)
		if (wnd instanceof WndBag) return false;
		Hero owner = h;
		if (owner == null) {
			Hero[] ctx = uiContext();
			//opened by this player's own screen (inventory, item info, menus): nothing to share
			if (ctx == null) return false;
			owner = ctx[0];
			if (owner == null) {
				//a monster, a trap...: a message with nothing to press is for everybody
				if (buttonsOf( wnd ).isEmpty()) return false;
				owner = ctx[1];
				if (owner == null) return false;
			}
		}
		//opened by game logic: every phone numbers it the same way; only its player sees it, and that
		//player's presses travel to every phone as commands (see routeClick / routeBack)
		registerUi( owner, wnd );
		if (!owner.isLocalHero()) {
			//kept here only to carry out its player's presses: it must not catch taps on this screen
			wnd.active = false;
			wnd.visible = false;
			return true;
		}
		return false;
	}

	// ------------------------------------------------------------------ windows and lists opened by game logic

	/** screen tasks posted by multiplayer itself: they never count as game logic opening a window */
	private static final ThreadLocal<Boolean> plainPost = new ThreadLocal<>();

	/** a multiplayer game is being set up or played (settings and records of one phone must not matter) */
	public static boolean inGame() {
		return active || pendingParty != null;
	}

	/** spending a talent point from the hero window: a command, so every phone spends it */
	public static void upgradeTalent( com.shatteredpixel.shatteredpixeldungeon.actors.hero.Talent t, int tier ) {
		submit( Command.talent( t.name(), tier ) );
	}

	private static final ThreadLocal<Hero> msgHero = new ThreadLocal<>();

	/** messages from here on are about this hero only (shown on its player's screen); returns what to restore */
	public static Hero personalBegin( Hero h ) {
		Hero prev = msgHero.get();
		msgHero.set( h );
		return prev;
	}

	public static void personalEnd( Hero prev ) {
		msgHero.set( prev );
	}

	/** The hero a message being written right now is about, if that is clear (null: about the world, or unclear). */
	private static Hero messageHero() {
		Hero h = msgHero.get();
		if (h != null) return h;
		Thread t = Thread.currentThread();
		if (t == Dungeon.simThread) {
			com.shatteredpixel.shatteredpixeldungeon.actors.Actor cur = com.shatteredpixel.shatteredpixeldungeon.actors.Actor.currentActor();
			if (cur instanceof Hero) return (Hero) cur;
			if (cur instanceof com.shatteredpixel.shatteredpixeldungeon.actors.buffs.Buff
					&& ((com.shatteredpixel.shatteredpixeldungeon.actors.buffs.Buff) cur).target instanceof Hero) {
				return (Hero) ((com.shatteredpixel.shatteredpixeldungeon.actors.buffs.Buff) cur).target;
			}
			if (cur instanceof com.shatteredpixel.shatteredpixeldungeon.actors.mobs.Mob
					&& ((com.shatteredpixel.shatteredpixeldungeon.actors.mobs.Mob) cur).mpEnemy() instanceof Hero) {
				return (Hero) ((com.shatteredpixel.shatteredpixeldungeon.actors.mobs.Mob) cur).mpEnemy();
			}
			//(a hero's turn that already handed back control, e.g. a command it is carrying out)
			Hero r = replaying.get();
			return r;
		}
		if (t == Dungeon.renderSimThread && Dungeon.renderSimHero != null) return Dungeon.renderSimHero;
		return null;
	}

	/** A message written to "you" about another player's hero is rewritten with that hero's name. */
	public static String personalizeMessage( String text ) {
		if (!active) return text;
		if (text == null || Dungeon.heroes.size() < 2) return text;
		try {
			Hero h = messageHero();
			if (h == null || h.isLocalHero()) return text;
			com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroLook look =
					com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroLook.decode( h.mpLook );
			return MpText.thirdPerson( text, nameOf( h ), look == null ? 0 : Math.max( 0, look.gender ) );
		} catch (RuntimeException e) {
			return text;
		}
	}

	// ------------------------------------------------------------------ party chat

	private static final ArrayList<String> chat = new ArrayList<>();
	public static volatile int chatUnread = 0;
	public static volatile int chatCount = 0;

	public static ArrayList<String> chatHistory() {
		synchronized (chat) {
			return new ArrayList<>( chat );
		}
	}

	/**
	 * Keeps only what the game's fonts can draw: letters, digits, spaces and punctuation. Emoji and other symbols
	 * are dropped (the computer version crashed on them).
	 */
	public static String cleanChat( String text ) {
		if (text == null) return "";
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt( i );
			if (Character.isSurrogate( c )) continue;
			if (Character.isLetterOrDigit( c )) { sb.append( c ); continue; }
			if (c == '\n' || c == '\t' || Character.isSpaceChar( c )) { sb.append( ' ' ); continue; }
			switch (Character.getType( c )) {
				case Character.CONNECTOR_PUNCTUATION: case Character.DASH_PUNCTUATION:
				case Character.START_PUNCTUATION: case Character.END_PUNCTUATION:
				case Character.INITIAL_QUOTE_PUNCTUATION: case Character.FINAL_QUOTE_PUNCTUATION:
				case Character.OTHER_PUNCTUATION: case Character.MATH_SYMBOL: case Character.CURRENCY_SYMBOL:
					if (c < 0x2000) sb.append( c );
					break;
				default:
					break;
			}
		}
		String out = sb.toString().trim();
		return out.length() > 160 ? out.substring( 0, 160 ) : out;
	}

	/** A chat line (also our own). Not part of the game: no command, no sync. Works in the lobby too. */
	public static void chatShow( String name, String text, boolean mine ) {
		text = cleanChat( text );
		if (text.isEmpty()) return;
		if (name == null || name.isEmpty()) name = "Someone";
		final String line = name + ": " + text;
		synchronized (chat) {
			chat.add( line );
			while (chat.size() > 100) chat.remove( 0 );
		}
		chatCount++;
		if (!mine) chatUnread++;
		ShatteredPixelDungeon.runOnRenderThread( new Callback() {
			@Override
			public void call() {
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.h( line );
			}
		} );
	}

	public static void sendChat( String text ) {
		Session s = Session.current;
		if (s == null || text == null || text.trim().isEmpty()) return;
		s.sendChat( text.trim() );
	}

	public static boolean hideMessage() {
		if (!active) return false;
		Hero h = msgHero.get();
		return h != null && !h.isLocalHero();
	}

	public static void postPlain( Callback c ) {
		Boolean before = plainPost.get();
		plainPost.set( Boolean.TRUE );
		try {
			ShatteredPixelDungeon.runOnRenderThread( c );
		} finally {
			plainPost.set( before );
		}
	}

	/**
	 * screen thread only: whose game logic posted the screen task that is running now:
	 * [0] = the hero whose own action it was (or null: a monster, a trap...), [1] = the hero in charge of that turn
	 */
	private static volatile Hero[] uiCtx = null;
	/** game thread: who a window opened right now belongs to, when the acting character is not that hero */
	private static final ThreadLocal<Hero> uiOwnerOverride = new ThreadLocal<>();

	public static void setUiOwner( Hero h ) {
		uiOwnerOverride.set( h );
	}

	/** who a window/list opened right now belongs to (see uiCtx), or null if this player's own screen opened it */
	static Hero[] uiContext() {
		if (!active) return null;
		if (Boolean.TRUE.equals( plainPost.get() )) return null;
		Thread t = Thread.currentThread();
		if (t == com.watabou.utils.Random.renderThread) return uiCtx;
		if (!"SHPD Actor Thread".equals( t.getName() )) return null;
		Hero o = uiOwnerOverride.get();
		if (o != null) return new Hero[]{ o, o };
		Hero action = replaying.get();
		if (action == null) {
			com.shatteredpixel.shatteredpixeldungeon.actors.Actor cur = com.shatteredpixel.shatteredpixeldungeon.actors.Actor.currentActor();
			if (cur instanceof Hero) action = (Hero) cur;
		}
		return new Hero[]{ action, Dungeon.hero() };
	}

	/** the hero a window/list opened right now belongs to, or null if this player's own screen opened it */
	static Hero uiOwner() {
		Hero[] c = uiContext();
		if (c == null) return null;
		return c[0] != null ? c[0] : c[1];
	}

	public static final com.watabou.noosa.Game.PostContext POST_CONTEXT = new com.watabou.noosa.Game.PostContext() {
		@Override
		public Object capture() {
			return uiContext();
		}

		@Override
		public Object enter( Object ctx ) {
			Object[] prev = new Object[]{ uiCtx, Dungeon.renderSimHero, Dungeon.renderSimThread };
			Hero[] c = (Hero[]) ctx;
			uiCtx = c;
			//game logic run from here (a window being built) sees the hero it belongs to, on every phone
			Dungeon.renderSimHero = c[0] != null ? c[0] : c[1];
			Dungeon.renderSimThread = Thread.currentThread();
			return prev;
		}

		@Override
		public void exit( Object prev ) {
			Object[] p = (Object[]) prev;
			uiCtx = (Hero[]) p[0];
			Dungeon.renderSimHero = (Hero) p[1];
			Dungeon.renderSimThread = (Thread) p[2];
		}
	};

	private static final java.util.LinkedHashMap<Integer, Object> uiReg = new java.util.LinkedHashMap<>();

	private static int uiKey( Hero h, int seq ) {
		return partyIndexOf( h ) * 1000000 + seq;
	}

	private static synchronized int registerUi( Hero owner, Object ui ) {
		int seq = owner.mpUiSeq++;
		uiReg.put( uiKey( owner, seq ), ui );
		StackTraceElement site = null;
		for (StackTraceElement e : new Throwable().getStackTrace()) {
			String cn = e.getClassName();
			if (!cn.contains( ".multiplayer." ) && !cn.endsWith( ".GameScene" ) && !cn.contains( ".ui.Window" )) {
				site = e;
				break;
			}
		}
		MpLog.add( "ui#" + seq + " hero" + partyIndexOf( owner ) + " " + ui.getClass().getSimpleName()
				+ (site == null ? "" : " from " + site.getClassName().substring( site.getClassName().lastIndexOf( '.' ) + 1 ) + "." + site.getMethodName() + ":" + site.getLineNumber())
				+ " on " + Thread.currentThread().getName() );
		uiItemCtx.put( uiKey( owner, seq ), Item.mpContext() );
		if (ui instanceof Window) {
			((Window) ui).mpOwner = owner;
			((Window) ui).mpUiSeq = seq;
		}
		while (uiReg.size() > 64) {
			Integer k = uiReg.keySet().iterator().next();
			uiReg.remove( k );
			uiItemCtx.remove( k );
		}
		return seq;
	}

	private static final java.util.HashMap<Integer, Object[]> uiItemCtx = new java.util.HashMap<>();

	private static synchronized Object[] uiItemContext( Hero h, int seq ) {
		return uiItemCtx.get( uiKey( h, seq ) );
	}

	private static synchronized Object findUi( Hero h, int seq ) {
		return uiReg.get( uiKey( h, seq ) );
	}

	private static synchronized void forgetUi( Hero h, int seq ) {
		uiReg.remove( uiKey( h, seq ) );
	}

	public static void forgetUi( Window w ) {
		if (w.mpOwner instanceof Hero) forgetUi( (Hero) w.mpOwner, w.mpUiSeq );
	}

	/** an item list opened by game logic outside a command (an NPC, a shop...): the pick travels as a command */
	public static boolean interceptItemAsync( final WndBag.ItemSelector sel ) {
		if (!active || sel == null) return false;
		final Hero owner = uiOwner();
		if (owner == null) return false;
		final int seq = registerUi( owner, sel );
		if (owner.isLocalHero()) {
			final WndBag.ItemSelector wrap = new WndBag.ItemSelector() {
				private boolean sent = false;

				@Override
				public String textPrompt() {
					return sel.textPrompt();
				}

				@Override
				public Class<? extends com.shatteredpixel.shatteredpixeldungeon.items.bags.Bag> preferredBag() {
					return sel.preferredBag();
				}

				@Override
				public boolean hideAfterSelecting() {
					return sel.hideAfterSelecting();
				}

				@Override
				public boolean itemSelectable( Item item ) {
					return sel.itemSelectable( item );
				}

				@Override
				public void onSelect( Item item ) {
					if (sent) return;
					sent = true;
					submit( Command.ui( seq, item == null ? -1 : itemIndex( owner, item ), "sel" ) );
				}
			};
			postPlain( new Callback() {
				@Override
				public void call() {
					GameScene.selectItem( wrap );
				}
			} );
		}
		return true;
	}

	/** a target question opened by game logic outside a command: the tap travels as a command */
	public static boolean interceptCellAsync( final CellSelector.Listener listener ) {
		if (!active || listener == null) return false;
		final Hero owner = uiOwner();
		if (owner == null) return false;
		final int seq = registerUi( owner, listener );
		if (owner.isLocalHero() && earlyCell >= 0 && System.currentTimeMillis() <= execPendingUntil + 3000) {
			//the player already tapped the target before the question came back from the host
			final int early = earlyCell;
			earlyCell = -1;
			execPendingUntil = 0;
			submit( Command.ui( seq, early, "cell" ) );
			return true;
		}
		if (owner.isLocalHero()) {
			final CellSelector.Listener wrap = new CellSelector.Listener() {
				private boolean sent = false;

				@Override
				public void onSelect( Integer cell ) {
					if (sent) return;
					sent = true;
					submit( Command.ui( seq, cell == null ? -1 : cell, "cell" ) );
				}

				@Override
				public String prompt() {
					return listener.prompt();
				}
			};
			postPlain( new Callback() {
				@Override
				public void call() {
					GameScene.selectCell( wrap );
				}
			} );
		}
		return true;
	}

	private static Window windowOf( com.watabou.noosa.Gizmo g ) {
		while (g != null && !(g instanceof Window)) g = g.parent;
		return (Window) g;
	}

	private static void collectButtons( com.watabou.noosa.Group g, ArrayList<com.shatteredpixel.shatteredpixeldungeon.ui.Button> out ) {
		Object[] ms = g.membersSnapshot();
		for (Object m : ms) {
			if (m instanceof com.shatteredpixel.shatteredpixeldungeon.ui.Button) out.add( (com.shatteredpixel.shatteredpixeldungeon.ui.Button) m );
			if (m instanceof com.watabou.noosa.Group) collectButtons( (com.watabou.noosa.Group) m, out );
		}
	}

	private static ArrayList<com.shatteredpixel.shatteredpixeldungeon.ui.Button> buttonsOf( Window w ) {
		ArrayList<com.shatteredpixel.shatteredpixeldungeon.ui.Button> out = new ArrayList<>();
		collectButtons( w, out );
		return out;
	}

	/** Screen thread: a press on a button. Returns true if it travels as a command instead of acting here. */
	public static boolean routeClick( com.shatteredpixel.shatteredpixeldungeon.ui.Button b ) {
		if (!active) return false;
		Window w = windowOf( b );
		if (w == null || !(w.mpOwner instanceof Hero)) return false;
		if (!((Hero) w.mpOwner).isLocalHero()) return true;
		if (b.mpLocal) return false;
		long now = System.currentTimeMillis();
		if (now < w.mpBusyUntil) return true;
		int idx = buttonsOf( w ).indexOf( b );
		if (idx < 0) return false;
		w.mpBusyUntil = now + 3000;
		String payload = w.mpPayload();
		submit( Command.ui( w.mpUiSeq, idx, payload == null ? "btn" : "btn:" + payload ) );
		return true;
	}

	/** Screen thread: back button / tap outside on a window. Returns true if it travels as a command. */
	public static boolean routeBack( Window w ) {
		if (!active || !(w.mpOwner instanceof Hero)) return false;
		if (!((Hero) w.mpOwner).isLocalHero()) return true;
		long now = System.currentTimeMillis();
		if (now < w.mpBusyUntil) return true;
		w.mpBusyUntil = now + 3000;
		submit( Command.ui( w.mpUiSeq, -1, "back" ) );
		return true;
	}

	/** Game thread: lets the screen thread finish what it was asked to do (e.g. building a window) */
	private static void drainScreenTasks() {
		final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch( 1 );
		postPlain( new Callback() {
			@Override
			public void call() {
				done.countDown();
			}
		} );
		try {
			done.await( 1, TimeUnit.SECONDS );
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static void applyUi( Hero hero, Command c ) {
		Object ui = findUi( hero, c.cell );
		if (ui == null) {
			drainScreenTasks();
			ui = findUi( hero, c.cell );
		}
		if (ui == null) {
			MpLog.add( "EVENT hero" + partyIndexOf( hero ) + " pressed '" + c.action + "' on window #" + c.cell + ", which this phone does not have" );
			return;
		}
		//the item being used when this was opened (another hero may have used one since)
		Item.mpSetContext( uiItemContext( hero, c.cell ) );
		if ("sel".equals( c.action ) && ui instanceof WndBag.ItemSelector) {
			forgetUi( hero, c.cell );
			((WndBag.ItemSelector) ui).onSelect( c.itemIndex < 0 ? null : itemAt( hero, c.itemIndex ) );
		} else if ("cell".equals( c.action ) && ui instanceof CellSelector.Listener) {
			forgetUi( hero, c.cell );
			((CellSelector.Listener) ui).onSelect( c.itemIndex < 0 ? null : c.itemIndex );
		} else if (ui instanceof Window) {
			Window w = (Window) ui;
			w.mpBusyUntil = 0;
			if ("back".equals( c.action )) {
				w.onBackPressed();
			} else {
				if (c.action != null && c.action.startsWith( "btn:" )) w.mpTakePayload( c.action.substring( 4 ) );
				ArrayList<com.shatteredpixel.shatteredpixeldungeon.ui.Button> bs = buttonsOf( w );
				if (c.itemIndex >= 0 && c.itemIndex < bs.size()) {
					bs.get( c.itemIndex ).mpClick();
				} else {
					MpLog.add( "EVENT window #" + c.cell + " has no button " + c.itemIndex + " here (" + bs.size() + " buttons)" );
				}
			}
		}
	}

	/** Called by a window button. Returns true if the choice was sent over the network instead. */
	public static boolean routeOption( WndOptions wnd, int index ) {
		if (!wnd.mpPending) return false;
		wnd.mpPending = false;
		sendAnswer( index, wnd.mpSeq );
		return true;
	}

	private static void closePromptsOnScreen() {
		postPlain( new Callback() {
			@Override
			public void call() {
				GameScene.cancel();
			}
		} );
	}

	// ------------------------------------------------------------------ game modes

	/** true in a co-operative run: heroes are friends and cannot hurt each other with attacks */
	public static boolean coop() {
		Party p = party;
		return active && p != null && p.mode == MODE_COOP;
	}

	/** co-op: a hero may step onto a cell a teammate stands on (but never stop there on purpose) */
	public static boolean walkThrough( com.shatteredpixel.shatteredpixeldungeon.actors.Char mover,
									   com.shatteredpixel.shatteredpixeldungeon.actors.Char other ) {
		return mover != other && mover instanceof Hero && other instanceof Hero && coop();
	}

	public static boolean pvp() {
		Party p = party;
		return active && p != null && p.mode != MODE_COOP;
	}

	public static boolean isArena() {
		Party p = party;
		return active && p != null && (p.mode == MODE_ARENA || p.mode == MODE_TEAM_ARENA);
	}

	public static boolean isRace() {
		Party p = party;
		return active && p != null && (p.mode == MODE_RACE || p.mode == MODE_TEAM_RACE);
	}

	/** Heroes of different teams fight each other in the PvP modes. */
	public static boolean hostile( com.shatteredpixel.shatteredpixeldungeon.actors.Char a,
								   com.shatteredpixel.shatteredpixeldungeon.actors.Char b ) {
		if (!pvp() || a == b || !(a instanceof Hero) || !(b instanceof Hero)) return false;
		Hero x = (Hero) a;
		Hero y = (Hero) b;
		return x.mpTeam != y.mpTeam && x.isAlive() && y.isAlive();
	}

	public static String nameOf( Hero h ) {
		Party p = party;
		int i = partyIndexOf( h );
		if (p == null || p.names == null || i < 0 || i >= p.names.length) return "Hero";
		return p.names[i];
	}

	// ------------------------------------------------------------------ death, revival, the end

	/** Called when a hero dies in a multiplayer game. */
	public static void onHeroDied( Hero h, Object cause ) {
		h.mpDead = true;
		h.curAction = null;
		//(dying on its own turn: a dead hero cannot end that turn itself)
		com.shatteredpixel.shatteredpixeldungeon.actors.Actor.mpRelease( h );
		StringBuilder how = new StringBuilder();
		StackTraceElement[] st = new Throwable().getStackTrace();
		for (int i = 2; i < st.length && i < 9; i++) {
			String c = st[i].getClassName();
			how.append( c.substring( c.lastIndexOf( '.' ) + 1 ) ).append( '.' ).append( st[i].getMethodName() )
					.append( ':' ).append( st[i].getLineNumber() ).append( i < 8 ? "<" : "" );
		}
		MpLog.add( "EVENT hero " + partyIndexOf( h ) + " died, depth " + Dungeon.depth + ", game time " + com.shatteredpixel.shatteredpixeldungeon.actors.Actor.now()
				+ ", cause " + (cause == null ? "none" : cause instanceof Class ? ((Class<?>) cause).getSimpleName() : cause.getClass().getSimpleName())
				+ " @" + h.pos + " thread " + Thread.currentThread().getName() + "\n        how: " + how );
		com.shatteredpixel.shatteredpixeldungeon.utils.GLog.n( nameOf( h ) + " has fallen." );
		if (finished) return;

		if (pvp()) {
			checkPvpEnd();
			return;
		}
		if (party.deathMode == DEATH_ENDS) {
			finish( nameOf( h ) + " has fallen. The run is over." );
			return;
		}
		if (!Dungeon.anyHeroAlive()) {
			finish( "Your party has fallen." );
			return;
		}
		checkStairsVote();
		landFallenIfFloorEmpty();
	}

	/**
	 * A hero fell down a chasm (Chasm.heroFall). If teammates are still on this floor, it leaves the floor and
	 * waits below (returns true); it lands where it fell when the party gets there. If it was the last one up
	 * here, returns false: then everybody falls now, like in the normal game.
	 */
	public static boolean fallAlone( final Hero h, int pos ) {
		if (!active || isArena() || party == null || Dungeon.heroes.size() < 2 || h == null) return false;
		h.mpFell = true;
		h.mpFallPos = pos;
		h.mpFallDepth = Dungeon.depth + 1;
		h.mpFallBranch = Dungeon.branch;
		h.mpFallPit = Dungeon.level instanceof com.shatteredpixel.shatteredpixeldungeon.levels.RegularLevel
				&& ((com.shatteredpixel.shatteredpixeldungeon.levels.RegularLevel) Dungeon.level).room( pos )
				instanceof com.shatteredpixel.shatteredpixeldungeon.levels.rooms.special.WeakFloorRoom;
		boolean othersHere = false;
		for (Hero o : Dungeon.heroes) {
			if (o != h && o.isAlive() && !o.mpDead && !o.mpLeft && !o.mpFell) othersHere = true;
		}
		if (!othersHere) return false;

		h.curAction = null;
		h.resting = false;
		com.shatteredpixel.shatteredpixeldungeon.actors.Actor.remove( h );
		for (com.shatteredpixel.shatteredpixeldungeon.actors.buffs.Buff b : h.buffs()) {
			com.shatteredpixel.shatteredpixeldungeon.actors.Actor.remove( b );
		}
		com.shatteredpixel.shatteredpixeldungeon.actors.Actor.mpRelease( h );
		MpLog.add( "EVENT hero" + partyIndexOf( h ) + " fell alone from @" + pos + " to depth " + h.mpFallDepth );
		com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( nameOf( h ) + " fell through the floor, and will land below when the party goes down." );
		postPlain( new Callback() {
			@Override
			public void call() {
				if (h.sprite != null) h.sprite.visible = false;
			}
		} );
		checkStairsVote();
		return true;
	}

	/** Nobody is left on this floor but some fell: the party follows them down (they land where they fell). */
	static void landFallenIfFloorEmpty() {
		if (!active || finished) return;
		boolean onFloor = false, fell = false;
		for (Hero o : Dungeon.heroes) {
			if (!o.isAlive() || o.mpDead || o.mpLeft) continue;
			if (o.mpFell) fell = true;
			else onFloor = true;
		}
		if (onFloor || !fell) return;
		MpLog.add( "EVENT nobody left on depth " + Dungeon.depth + ", following the heroes who fell" );
		com.shatteredpixel.shatteredpixeldungeon.levels.Level.beforeTransition();
		com.shatteredpixel.shatteredpixeldungeon.scenes.InterlevelScene.mode = com.shatteredpixel.shatteredpixeldungeon.scenes.InterlevelScene.Mode.FALL;
		com.shatteredpixel.shatteredpixeldungeon.scenes.InterlevelScene.fallIntoPit = false;
		com.watabou.noosa.Game.switchScene( com.shatteredpixel.shatteredpixeldungeon.scenes.InterlevelScene.class );
	}

	private static void checkPvpEnd() {
		java.util.LinkedHashSet<Integer> teams = new java.util.LinkedHashSet<>();
		Hero last = null;
		for (Hero h : Dungeon.heroes) {
			if (h.isAlive()) {
				teams.add( h.mpTeam );
				last = h;
			}
		}
		if (teams.size() > 1) return;
		if (teams.isEmpty() || last == null) {
			finish( "Nobody is left standing." );
		} else if (party.mode == MODE_TEAM_ARENA || party.mode == MODE_TEAM_RACE) {
			finish( "Team " + (last.mpTeam + 1) + " wins!" );
		} else {
			finish( nameOf( last ) + " wins!" );
		}
	}

	/** Called when a hero tries to take the stairs. Returns true if that must not happen. */
	public static boolean onTransition( Hero hero, com.shatteredpixel.shatteredpixeldungeon.levels.features.LevelTransition transition ) {
		//nobody leaves the arena
		if (isArena()) return true;
		//co-op: the whole party moves with whoever takes the stairs, so everybody gets a say first
		if (!pvp() && party != null && party.classes.length > 1 && !confirmStairs( hero, transition )) return true;
		if (!isRace() || finished) return false;
		boolean down = transition.type == com.shatteredpixel.shatteredpixeldungeon.levels.features.LevelTransition.Type.REGULAR_EXIT;
		if (down && Dungeon.depth >= RACE_DEPTH) {
			if (party.mode == MODE_TEAM_RACE) {
				finish( "Team " + (hero.mpTeam + 1) + " wins the race! (" + nameOf( hero ) + " reached the stairs first)" );
			} else {
				finish( nameOf( hero ) + " wins the race!" );
			}
			return true;
		}
		return false;
	}

	/**
	 * Render thread, every frame. The game waits for an attack animation to finish before the next actor goes.
	 * If that animation was cut short (its character died, or its sprite was replaced) the wait never ends and
	 * this phone freezes while the others play on. After a few seconds, finish the attack by hand.
	 */
	public static void watchStuckAnimation() {
		com.shatteredpixel.shatteredpixeldungeon.actors.Actor cur = com.shatteredpixel.shatteredpixeldungeon.actors.Actor.currentActor();
		if (cur instanceof Hero && ((Hero) cur).mpBusyFlag
				&& System.currentTimeMillis() - ((Hero) cur).mpBusySince > 8000) {
			//an item's animation never reported back: carry on rather than freeze everyone
			((Hero) cur).mpBusyFlag = false;
			MpLog.add( "EVENT hero" + partyIndexOf( (Hero) cur ) + "'s item animation never finished, carrying on" );
			cur.next();
			return;
		}
		if (!(cur instanceof com.shatteredpixel.shatteredpixeldungeon.actors.Char)) return;
		com.shatteredpixel.shatteredpixeldungeon.actors.Char ch = (com.shatteredpixel.shatteredpixeldungeon.actors.Char) cur;
		if (ch.sprite == null || ch.sprite.mpAttackAt == 0) return;
		if (System.currentTimeMillis() - ch.sprite.mpAttackAt < 3000) return;
		ch.sprite.mpAttackAt = 0;
		MpLog.add( "EVENT stuck attack animation of " + ch.getClass().getSimpleName() + ", finishing it by hand" );
		try {
			final com.shatteredpixel.shatteredpixeldungeon.actors.Char stuck = ch;
			Dungeon.runAsGame( stuck, new Runnable() {
				@Override
				public void run() {
					stuck.onAttackComplete();
				}
			} );
		} catch (RuntimeException e) {
			MpLog.recordCrash( e );
		}
	}

	// ------------------------------------------------------------------ the stairs vote

	/**
	 * A hero at the stairs asks the others; the party goes once everybody said yes. Each player's answer travels
	 * as a command (VOTE), so it counts the same on every phone; the windows are only this phone's screen.
	 * The player at the stairs gets a window too, to call it off.
	 */
	static final class StairsVote {
		final int id;
		final Hero taker;
		final com.shatteredpixel.shatteredpixeldungeon.levels.features.LevelTransition transition;
		final java.util.LinkedHashMap<Hero, Boolean> votes = new java.util.LinkedHashMap<>();

		StairsVote( int id, Hero taker, com.shatteredpixel.shatteredpixeldungeon.levels.features.LevelTransition transition ) {
			this.id = id;
			this.taker = taker;
			this.transition = transition;
		}
	}

	private static StairsVote stairsVote = null;
	private static StairsVote stairsApproved = null;
	private static int stairsVoteCount = 0;
	//this phone's own window for the vote going on (screen only)
	private static volatile Window stairsWindow = null;

	private static boolean votes( Hero h ) {
		return h != null && h.isAlive() && !h.mpDead && !h.mpFell && !h.mpLeft;
	}

	private static boolean stairsDown( com.shatteredpixel.shatteredpixeldungeon.levels.features.LevelTransition t ) {
		return t.type == com.shatteredpixel.shatteredpixeldungeon.levels.features.LevelTransition.Type.REGULAR_EXIT
				|| t.type == com.shatteredpixel.shatteredpixeldungeon.levels.features.LevelTransition.Type.BRANCH_EXIT;
	}

	/** Returns true if the party may go now; otherwise a vote was started (or is still going on). */
	private static boolean confirmStairs( Hero taker, com.shatteredpixel.shatteredpixeldungeon.levels.features.LevelTransition transition ) {
		if (stairsApproved != null && stairsApproved.taker == taker && stairsApproved.transition == transition) {
			stairsApproved = null;
			return true;
		}
		if (stairsVote != null) {
			if (stairsVote.taker == taker) {
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.i( "Still waiting for everybody at the stairs..." );
				if (taker.isLocalHero()) showStairsWindow();
			} else {
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( nameOf( stairsVote.taker ) + " is already asking to take the stairs." );
			}
			return false;
		}
		ArrayList<Hero> voters = new ArrayList<>();
		for (Hero h : Dungeon.heroes) if (h != taker && votes( h )) voters.add( h );
		if (voters.isEmpty()) return true;

		StairsVote v = new StairsVote( ++stairsVoteCount, taker, transition );
		for (Hero h : voters) v.votes.put( h, null );
		stairsVote = v;
		MpLog.add( "EVENT stairs vote " + v.id + " started by hero" + partyIndexOf( taker ) );
		com.shatteredpixel.shatteredpixeldungeon.utils.GLog.i( nameOf( taker ) + " wants to take the "
				+ (stairsDown( transition ) ? "stairs down" : "stairs up") + ". Waiting for everybody to say yes..." );
		showStairsWindow();
		return false;
	}

	/** This phone's window for the vote going on: the question for a voter, or "call it off" for the one at the stairs. */
	private static void showStairsWindow() {
		final StairsVote v = stairsVote;
		final Hero me = Dungeon.hero;
		if (v == null || me == null) return;
		final boolean taker = v.taker == me;
		if (!taker && !(v.votes.containsKey( me ) && v.votes.get( me ) == null && votes( me ))) return;
		final int id = v.id;
		final String text;
		if (taker) {
			StringBuilder waiting = new StringBuilder();
			for (java.util.Map.Entry<Hero, Boolean> e : v.votes.entrySet()) {
				if (e.getValue() == null && votes( e.getKey() )) {
					if (waiting.length() > 0) waiting.append( ", " );
					waiting.append( nameOf( e.getKey() ) );
				}
			}
			text = "Waiting for " + (waiting.length() == 0 ? "everybody" : waiting) + " to say yes.";
		} else {
			text = nameOf( v.taker ) + " is at the " + (stairsDown( v.transition ) ? "stairs down" : "stairs up")
					+ ". The whole party goes with them. Are you ready?";
		}
		postPlain( new Callback() {
			@Override
			public void call() {
				Window old = stairsWindow;
				if (old != null) old.hide();
				WndOptions w;
				if (taker) {
					w = new WndOptions( "Stairs", text, "Call it off", "Keep waiting" ) {
						@Override
						protected void onSelect( int index ) {
							if (index == 0) submit( Command.vote( id, false ) );
						}
					};
				} else {
					w = new WndOptions( "Stairs", text, "Yes, go", "Not yet" ) {
						@Override
						protected void onSelect( int index ) {
							submit( Command.vote( id, index == 0 ) );
						}

						@Override
						public void onBackPressed() {
							super.onBackPressed();
							//closed without an answer: say how to get the question back
							if (stairsVote != null && stairsVote.id == id) {
								com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( "Tap the stairs (or "
										+ nameOf( v.taker ) + ") to answer " + nameOf( v.taker ) + "." );
							}
						}
					};
				}
				stairsWindow = w;
				GameScene.show( w );
			}
		} );
	}

	/**
	 * Screen only: a tap on the stairs of the vote going on (or on the hero waiting there) brings the question
	 * back, for a player who closed it without answering. Returns true if the tap was used for that.
	 */
	public static boolean reopenStairsVote( int cell ) {
		StairsVote v = stairsVote;
		Hero me = Dungeon.hero;
		if (!active || v == null || me == null || cell < 0) return false;
		boolean onIt = cell == v.taker.pos || (v.transition != null && v.transition.inside( cell ));
		if (!onIt) return false;
		Window w = stairsWindow;
		if (w != null && w.parent != null) return true;
		boolean waitsForMe = v.taker == me || (v.votes.containsKey( me ) && v.votes.get( me ) == null && votes( me ));
		if (!waitsForMe) return false;
		showStairsWindow();
		return true;
	}

	private static void hideStairsWindow() {
		postPlain( new Callback() {
			@Override
			public void call() {
				Window w = stairsWindow;
				stairsWindow = null;
				if (w != null && w.parent != null) w.hide();
			}
		} );
	}

	/** A VOTE command: carried out on every phone, as that hero's command. */
	private static void stairsAnswer( Hero h, int id, boolean yes ) {
		StairsVote v = stairsVote;
		if (v == null || v.id != id) return;
		if (h == v.taker) {
			if (!yes) {
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.i( nameOf( h ) + " called off the stairs." );
				endStairsVote();
			}
			return;
		}
		if (!v.votes.containsKey( h )) return;
		if (!yes) {
			com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( nameOf( h ) + " isn't ready yet." );
			endStairsVote();
			return;
		}
		v.votes.put( h, Boolean.TRUE );
		com.shatteredpixel.shatteredpixeldungeon.utils.GLog.i( nameOf( h ) + " is ready." );
		if (v.taker.isLocalHero()) showStairsWindow();
		checkStairsVote();
	}

	private static void endStairsVote() {
		stairsVote = null;
		hideStairsWindow();
	}

	/** Everybody who still has a say said yes: the party goes. (Also called when someone leaves, dies or falls.) */
	static void checkStairsVote() {
		StairsVote v = stairsVote;
		if (v == null) return;
		if (!votes( v.taker )) {
			com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( "The stairs vote was called off." );
			endStairsVote();
			return;
		}
		for (java.util.Map.Entry<Hero, Boolean> e : v.votes.entrySet()) {
			if (votes( e.getKey() ) && e.getValue() == null) return;
		}
		endStairsVote();
		MpLog.add( "EVENT stairs vote " + v.id + " passed" );
		com.shatteredpixel.shatteredpixeldungeon.utils.GLog.p( "Everybody is ready. Off we go!" );
		stairsApproved = v;
		//the party goes as if the hero at the stairs had just stepped on them
		Hero prevSim = Dungeon.simHero;
		Dungeon.simHero = v.taker;
		try {
			Dungeon.level.activateTransition( v.taker, v.transition );
		} finally {
			Dungeon.simHero = prevSim;
			stairsApproved = null;
		}
	}

	/** Repairs: the vote going on travels with the snapshot. */
	public static void storeStairsVote( com.watabou.utils.Bundle b ) {
		b.put( "svc", stairsVoteCount );
		StairsVote v = stairsVote;
		if (v == null || Dungeon.level == null) return;
		int t = Dungeon.level.transitions.indexOf( v.transition );
		if (t < 0) return;
		b.put( "svid", v.id );
		b.put( "svtaker", partyIndexOf( v.taker ) );
		b.put( "svtrans", t );
		int[] who = new int[v.votes.size()];
		int[] said = new int[v.votes.size()];
		int i = 0;
		for (java.util.Map.Entry<Hero, Boolean> e : v.votes.entrySet()) {
			who[i] = partyIndexOf( e.getKey() );
			said[i] = e.getValue() == null ? 0 : 1;
			i++;
		}
		b.put( "svwho", who );
		b.put( "svsaid", said );
	}

	public static void restoreStairsVote( com.watabou.utils.Bundle b ) {
		stairsVote = null;
		stairsApproved = null;
		if (b.contains( "svc" )) stairsVoteCount = b.getInt( "svc" );
		if (!b.contains( "svid" ) || Dungeon.level == null) {
			hideStairsWindow();
			return;
		}
		int ti = b.getInt( "svtrans" );
		int taker = b.getInt( "svtaker" );
		if (ti < 0 || ti >= Dungeon.level.transitions.size() || taker < 0 || taker >= Dungeon.heroes.size()) return;
		StairsVote v = new StairsVote( b.getInt( "svid" ), Dungeon.heroes.get( taker ), Dungeon.level.transitions.get( ti ) );
		int[] who = b.getIntArray( "svwho" );
		int[] said = b.getIntArray( "svsaid" );
		for (int i = 0; i < who.length; i++) {
			if (who[i] >= 0 && who[i] < Dungeon.heroes.size()) {
				v.votes.put( Dungeon.heroes.get( who[i] ), said[i] == 1 ? Boolean.TRUE : null );
			}
		}
		stairsVote = v;
		showStairsWindow();
	}

	/** The host removed this phone from the game: everything stops, and the player goes back to the menu. */
	public static void removedByHost() {
		frozen = true;
		finished = true;
		postPlain( new Callback() {
			@Override
			public void call() {
				if (!(com.watabou.noosa.Game.scene() instanceof GameScene)) return;
				GameScene.show( new WndOptions( "Removed", "The host removed you from the game.", "Back to the menu" ) {
					@Override
					protected void onSelect( int index ) {
						leaveToMenu();
					}

					@Override
					public void onBackPressed() {
						super.onBackPressed();
						leaveToMenu();
					}
				} );
			}
		} );
	}

	private static void leaveToMenu() {
		end();
		ShatteredPixelDungeon.switchNoFade( com.shatteredpixel.shatteredpixeldungeon.scenes.TitleScene.class );
	}

	/** Dead heroes come back when the party reaches another floor (co-op, "revive" setting). */
	public static void reviveAll() {
		if (!active || restoring || pvp() || party == null || (party.deathMode != DEATH_REVIVE && party.deathMode != DEATH_REVIVE_BOSS)) return;
		//a fallen hero returns just before each boss: on arriving at floors 5, 10, 15 ...
		if (party.deathMode == DEATH_REVIVE_BOSS && (Dungeon.depth < 5 || Dungeon.depth % 5 != 0)) return;
		for (Hero h : Dungeon.heroes) {
			if (h.mpDead && !h.mpLeft) {
				MpLog.add( "EVENT reviving hero " + partyIndexOf( h ) + " on depth " + Dungeon.depth );
				h.mpDead = false;
				h.HP = Math.max( 1, h.HT / 2 );
				//a revived hero starts clean: no fall damage, bleeding or crippling from before
				for (Class<? extends com.shatteredpixel.shatteredpixeldungeon.actors.buffs.Buff> bc : new Class[]{
						com.shatteredpixel.shatteredpixeldungeon.levels.features.Chasm.Falling.class,
						com.shatteredpixel.shatteredpixeldungeon.actors.buffs.Bleeding.class,
						com.shatteredpixel.shatteredpixeldungeon.actors.buffs.Cripple.class }) {
					com.shatteredpixel.shatteredpixeldungeon.actors.buffs.Buff b = h.buff( bc );
					if (b != null) b.detach();
				}
				h.mpFell = false;
				try {
					h.live();
					h.mpReactivateItems();
				} catch (RuntimeException e) {
					MpLog.recordCrash( e );
				}
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.p( nameOf( h ) + " is back on their feet." );
			}
		}
	}

	/** a disconnected player's hero leaves the game (same moment on every phone: it is a command) */
	private static void heroLeaves( final Hero h ) {
		if (h.mpLeft) return;
		h.mpLeftAlive = h.isAlive() && !h.mpDead && !h.mpFell;
		h.mpLeftHP = h.HP;
		h.mpLeft = true;
		h.mpDead = true;
		h.curAction = null;
		h.resting = false;
		MpLog.add( "EVENT hero " + partyIndexOf( h ) + " left the game" );
		com.shatteredpixel.shatteredpixeldungeon.utils.GLog.n( nameOf( h ) + " left the game." );
		postPlain( new Callback() {
			@Override
			public void call() {
				if (h.sprite != null) h.sprite.killAndErase();
			}
		} );
		h.destroy();
		com.shatteredpixel.shatteredpixeldungeon.actors.Actor.mpRelease( h );
		if (finished) return;
		if (pvp()) {
			checkPvpEnd();
			return;
		}
		if (!Dungeon.anyHeroAlive()) {
			finish( "Your party has fallen." );
			return;
		}
		boolean othersLeft = true;
		for (Hero o : Dungeon.heroes) {
			if (!o.isLocalHero() && !o.mpLeft) othersLeft = false;
		}
		if (othersLeft) {
			com.shatteredpixel.shatteredpixeldungeon.utils.GLog.p( "Everyone else has left. The game carries on with just you." );
		}
		checkStairsVote();
		landFallenIfFloorEmpty();
	}

	/** Ends the run for everybody and shows who won. */
	public static void finish( final String message ) {
		if (finished) return;
		finished = true;
		postPlain( new Callback() {
			@Override
			public void call() {
				if (!(com.watabou.noosa.Game.scene() instanceof GameScene)) return;
				GameScene.show( new WndOptions( "Game over", message, "Keep watching", "Back to the menu" ) {
					@Override
					protected void onSelect( int index ) {
						if (index == 0) return;
						end();
						ShatteredPixelDungeon.switchNoFade( com.shatteredpixel.shatteredpixeldungeon.scenes.TitleScene.class );
					}
				} );
			}
		} );
	}

	// ------------------------------------------------------------------ checking that all phones agree

	private static long mix( long h, long v ) {
		h ^= v;
		h *= 1099511628211L;
		h ^= (h >>> 29);
		return h;
	}

	/** A fingerprint of the game. It is the same on every phone as long as they agree. */
	/**
	 * In multiplayer the level's "hero field of view" is everything ANY hero can see right now. It is rebuilt
	 * from the heroes' own fields of view every time a hero acts, so every phone has the same one, and so every
	 * screen shows what the whole party sees (loot a teammate uncovered, for example).
	 */
	public static void mergeFov() {
		com.shatteredpixel.shatteredpixeldungeon.levels.Level level = Dungeon.level;
		if (!active || level == null || level.heroFOV == null) return;
		//only the game's own thread may change what the party sees: monsters appear where nobody looks, so a
		//change made by the screen at a different moment on each phone would make them appear in different places
		if (Thread.currentThread() != Dungeon.simThread) return;
		boolean[] out = level.heroFOV;
		boolean[] merged = new boolean[out.length];
		int w = level.width();
		for (Hero h : Dungeon.heroes) {
			if (!h.isAlive() || h.mpDead || h.mpFell) continue;
			boolean[] f = h.fieldOfView;
			if (f == null || f == out || f.length != out.length) continue;
			for (int i = 0; i < out.length; i++) if (f[i]) merged[i] = true;
		}
		System.arraycopy( merged, 0, out, 0, out.length );
		//cells any teammate has seen count as seen on every screen
		int minX = Integer.MAX_VALUE, maxX = -1, minY = Integer.MAX_VALUE, maxY = -1;
		for (int i = 0; i < out.length; i++) {
			if (out[i] && !level.visited[i]) {
				level.visited[i] = true;
				int x = i % w, y = i / w;
				if (x < minX) minX = x;
				if (x > maxX) maxX = x;
				if (y < minY) minY = y;
				if (y > maxY) maxY = y;
			}
		}
		if (maxX >= 0) {
			com.shatteredpixel.shatteredpixeldungeon.scenes.GameScene.updateFog( minX, minY, maxX - minX + 1, maxY - minY + 1 );
		}
		//what a teammate's move uncovered (or what they just killed) shows up on this screen straight away,
		//not only when our own hero next takes a turn
		com.shatteredpixel.shatteredpixeldungeon.scenes.GameScene.afterObserve();
	}

	//what the last screen tap did (shown on the status line while we hunt for problems)
	public static volatile String tapInfo = "";
	public static volatile int tapCount = 0;

	/** The parts the hash is built from, so that two phones can be compared in the log. */
	public static String hashParts() {
		StringBuilder sb = new StringBuilder();
		sb.append( "d" ).append( Dungeon.depth ).append( " g" ).append( Dungeon.gold );
		sb.append( " rng" ).append( Long.toHexString( com.watabou.utils.Random.baseState() ) );
		long posSum = 0, hpSum = 0;
		int n = 0;
		for (com.shatteredpixel.shatteredpixeldungeon.actors.Char c : com.shatteredpixel.shatteredpixeldungeon.actors.Actor.chars()) {
			n++;
			posSum += (long) c.pos * (c.id() + 1);
			hpSum += (long) c.HP * (c.id() + 1);
		}
		sb.append( " chars" ).append( n ).append( " pos" ).append( posSum ).append( " hp" ).append( hpSum );
		sb.append( " heaps" ).append( Dungeon.level == null ? 0 : Dungeon.level.heaps.valueList().size() );
		sb.append( " clk " ).append( MpClocks.hashText() );
		//(the rest of what stateHash covers, so a mismatch always shows where it is)
		long heapSig = 0;
		if (Dungeon.level != null) {
			for (com.shatteredpixel.shatteredpixeldungeon.items.Heap heap : Dungeon.level.heaps.valueList()) {
				com.shatteredpixel.shatteredpixeldungeon.items.Item top = heap.peek();
				heapSig = heapSig * 31 + heap.pos * 7L + heap.size() * 131L + (top == null ? 0 : top.getClass().getName().hashCode());
			}
		}
		sb.append( " hs" ).append( Long.toHexString( heapSig & 0xFFFFFFL ) );
		for (Hero hero : Dungeon.heroes) {
			int items = 0;
			for (Item i : hero.belongings) items += i.quantity();
			sb.append( " H" ).append( hero.lvl ).append( '/' ).append( hero.exp ).append( '/' ).append( items );
		}
		sb.append( " [" );
		for (com.shatteredpixel.shatteredpixeldungeon.actors.Char c : com.shatteredpixel.shatteredpixeldungeon.actors.Actor.chars()) {
			sb.append( c.getClass().getSimpleName() ).append( '#' ).append( c.id() ).append( '@' ).append( c.pos ).append( ':' ).append( c.HP ).append( '/' ).append( c.HT ).append( ' ' );
		}
		sb.append( ']' );
		return sb.toString();
	}

	/** Multiplayer only: how many more rooms a floor gets for this party (1 for one player): +25% per extra player. */
	public static float roomScale() {
		return 1f + 0.25f * (partySize() - 1);
	}

	/** Multiplayer only: how many more monsters a floor gets (1 for one player). */
	public static float mobScale() {
		switch (partySize()) {
			case 2: return 1.3f;
			case 3: return 1.5f;
			case 4: return 1.7f;
			default: return 1f;
		}
	}

	/**
	 * The challenges a party of this size plays with, picked from the room's seed so every phone agrees:
	 * 3 players get Swarm Intelligence or Champion enemies, 4 players get Stronger bosses.
	 */
	public static int autoChallenges( int players, long seed ) {
		if (players >= 4) return com.shatteredpixel.shatteredpixeldungeon.Challenges.STRONGER_BOSSES;
		if (players == 3) {
			long h = seed * 0x9E3779B97F4A7C15L;
			return ((h >>> 40) & 1) == 0
					? com.shatteredpixel.shatteredpixeldungeon.Challenges.SWARM_INTELLIGENCE
					: com.shatteredpixel.shatteredpixeldungeon.Challenges.CHAMPION_ENEMIES;
		}
		return 0;
	}

	/** What the room's size does to the dungeon, for the lobby. */
	public static String partyRulesText( int players ) {
		switch (players) {
			case 2: return "2 players: bigger floors, more monsters.";
			case 3: return "3 players: bigger floors, more monsters, and a random challenge: Swarm Intelligence or Champion enemies.";
			case 4: return "4 players: the biggest floors, the most monsters, and Stronger bosses.";
			default: return "";
		}
	}

	private static Item rollChestReward() {
		Item last = null;
		for (int tries = 0; tries < 12; tries++) {
			Item it = com.shatteredpixel.shatteredpixeldungeon.items.Generator.random();
			if (it == null || com.shatteredpixel.shatteredpixeldungeon.Challenges.isItemBlocked( it )) continue;
			last = it;
			//a locked chest holds something worth a key: an artifact or an upgradable item
			if (it instanceof com.shatteredpixel.shatteredpixeldungeon.items.artifacts.Artifact || it.isUpgradable()) return it;
		}
		return last;
	}

	/**
	 * A key opened a locked chest: every other living hero gets their own roll of the same kind, wherever they are
	 * (so nobody has to fight over it, and keys stay shared). Runs inside the opener's action, so every phone does it
	 * at the same point.
	 */
	public static void shareBag( com.shatteredpixel.shatteredpixeldungeon.items.bags.Bag bag, Hero finder ) {
		if (!active || restoring || Dungeon.heroes.size() < 2 || finder == null) return;
		for (Hero h : new ArrayList<>( Dungeon.heroes )) {
			if (h == finder || h.mpLeft || h.mpDead || !h.isAlive()) continue;
			if (h.belongings.getItem( bag.getClass() ) != null) continue;
			Hero previous = Dungeon.simHero;
			Hero prevMsg = personalBegin( h );
			try {
				Dungeon.simHero = h;
				com.shatteredpixel.shatteredpixeldungeon.items.bags.Bag copy = bag.getClass().newInstance();
				copy.identify();
				if (copy.collect( h.belongings.backpack )) {
					com.shatteredpixel.shatteredpixeldungeon.utils.GLog.p( nameOf( finder ) + " found " + copy.name() + ", and the party shares it." );
				}
			} catch (Exception e) {
				MpLog.recordCrash( new RuntimeException( e ) );
			} finally {
				Dungeon.simHero = previous;
				personalEnd( prevMsg );
			}
		}
	}

	public static void shareChestReward( Hero opener ) {
		if (!active || Dungeon.heroes.size() < 2) return;
		for (Hero h : new ArrayList<>( Dungeon.heroes )) {
			if (h == opener || h.mpLeft || h.mpDead || !h.isAlive()) continue;
			Item reward = rollChestReward();
			if (reward == null) continue;
			Hero previous = Dungeon.simHero;
			Hero prevMsg = personalBegin( h );
			try {
				Dungeon.simHero = h;
				if (!reward.collect( h.belongings.backpack )) {
					Dungeon.level.drop( reward, h.pos );
				}
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.p( "The chest " + nameOf( opener ) + " opened held "
						+ reward.name() + " for you too." );
			} finally {
				Dungeon.simHero = previous;
				personalEnd( prevMsg );
			}
		}
	}

	/** How many players share the dungeon (1 when not in multiplayer). Used to scale loot. */
	public static int partySize() {
		return active && party != null ? Math.max( 1, party.classes.length ) : 1;
	}

	public static long stateHash() {
		long h = 1469598103934665603L;
		h = mix( h, Dungeon.depth );
		h = mix( h, Dungeon.gold );
		h = mix( h, com.watabou.utils.Random.baseState() );
		ArrayList<com.shatteredpixel.shatteredpixeldungeon.actors.Char> chars =
				new ArrayList<>( com.shatteredpixel.shatteredpixeldungeon.actors.Actor.chars() );
		java.util.Collections.sort( chars, new java.util.Comparator<com.shatteredpixel.shatteredpixeldungeon.actors.Char>() {
			@Override
			public int compare( com.shatteredpixel.shatteredpixeldungeon.actors.Char a, com.shatteredpixel.shatteredpixeldungeon.actors.Char b ) {
				return a.id() - b.id();
			}
		} );
		for (com.shatteredpixel.shatteredpixeldungeon.actors.Char c : chars) {
			h = mix( h, c.id() );
			h = mix( h, c.pos );
			h = mix( h, c.HP );
			h = mix( h, c.HT );
			h = mix( h, c.getClass().getName().hashCode() );
		}
		//what lies on the floor (loot, dew...) must match too
		if (Dungeon.level != null) {
			for (com.shatteredpixel.shatteredpixeldungeon.items.Heap heap : Dungeon.level.heaps.valueList()) {
				h = mix( h, heap.pos );
				h = mix( h, heap.size() );
				com.shatteredpixel.shatteredpixeldungeon.items.Item top = heap.peek();
				if (top != null) h = mix( h, top.getClass().getName().hashCode() );
			}
		}
		for (Hero hero : Dungeon.heroes) {
			h = mix( h, hero.lvl );
			h = mix( h, hero.exp );
			int n = 0;
			for (Item i : hero.belongings) n += i.quantity();
			h = mix( h, n );
		}
		return h;
	}

	/** A short line for the screen, so that a stuck game can be photographed and diagnosed. */
	public static String debugText() {
		StringBuilder sb = new StringBuilder();
		Session s = Session.current;
		sb.append( s == null ? "no session" : s.debugInfo() );
		sb.append( " n" ).append( cmdCounter );
		sb.append( " taps" ).append( tapCount ).append( ' ' ).append( tapInfo );
		sb.append( " thr:" ).append( GameScene.actorThreadInfo() );
		sb.append( " cur:" ).append( com.shatteredpixel.shatteredpixeldungeon.actors.Actor.debugCurrent() );
		String wr = waitReason;
		if (wr != null) sb.append( " WAIT " ).append( (System.currentTimeMillis() - waitSince) / 1000 ).append( "s: " ).append( wr );
		if (finished) sb.append( " FIN" );
		if (frozen) sb.append( " FROZEN" );
		sb.append( ' ' ).append( MpClocks.debugText() ).append( " in" ).append( inbox.size() );
		for (int i = 0; i < Dungeon.heroes.size(); i++) {
			Hero h = Dungeon.heroes.get( i );
			sb.append( "\n" ).append( i ).append( h == Dungeon.hero ? "*" : "" ).append( h.mpDead ? " dead" : "" )
					.append( " c" ).append( h.queuedCommands.size() )
					.append( " a" ).append( h.promptAnswers.size() )
					.append( h.curAction == null ? "" : " " + h.curAction.getClass().getSimpleName() )
					.append( h.resting ? " rest" : "" )
					.append( " t" ).append( (int) h.cooldown() );
		}
		return sb.toString();
	}

	private static final java.util.HashSet<String> racesSeen = new java.util.HashSet<>();

	/** Diagnostics: the screen ran game logic (for "actor") while the game thread was in "busy"'s turn. */
	public static void noteScreenRace( com.shatteredpixel.shatteredpixeldungeon.actors.Actor busy,
	                                   com.shatteredpixel.shatteredpixeldungeon.actors.Actor actor, String where ) {
		String key = where;
		synchronized (racesSeen) {
			if (racesSeen.size() > 50 || !racesSeen.add( key )) return;
		}
		MpLog.add( "EVENT screen game logic during another turn: " + (actor == null ? "?" : actor.getClass().getSimpleName())
				+ " while " + busy.getClass().getSimpleName() + " acts, at " + where );
	}

	/** Called on the actor thread right after a hero carried out a command. */
	public static void afterCommand( Hero hero ) {
		cmdCounter++;
	}

	// ------------------------------------------------------------------ host decisions waiting to be handed to heroes

	static final class Pending {
		final int idx;
		final Command c;
		Pending( int idx, Command c ) {
			this.idx = idx;
			this.c = c;
		}
	}

	/**
	 * Decisions in the host's order. With separate clocks it matters at which moment a hero gets a command, so
	 * they are not put in the heroes' queues when they arrive, but by the game itself, one at a time, whenever
	 * no clock can move on without one (MpClocks.next). That moment is the same on every phone.
	 */
	static final java.util.concurrent.ConcurrentLinkedQueue<Pending> inbox = new java.util.concurrent.ConcurrentLinkedQueue<>();

	static void post( int idx, Command c ) {
		inbox.add( new Pending( idx, c ) );
	}

	static void clearInbox() {
		inbox.clear();
	}

	/** Hands the oldest decision to its hero. Returns false if there was none. */
	static boolean deliverNext() {
		Pending p = inbox.poll();
		if (p == null) return false;
		if (p.idx < 0 || (p.idx >= Dungeon.heroes.size() && p.c.type != Command.JOIN)) return true;
		if (p.c.type == Command.JOIN) {
			applyJoin( p.idx, p.c );
			return true;
		}
		Hero h = Dungeon.heroes.get( p.idx );
		//a fallen hero takes no turns, so it would never read this; it simply must not be revived
		if (p.c.type == Command.LEAVE && h.mpDead) h.mpLeft = true;
		h.queuedCommands.add( p.c );
		return true;
	}

	/**
	 * Called on the actor thread when every clock waits for a command. The host decides what it can (the next
	 * step of a walk, a pass for a teammate who keeps a fight waiting too long), or sends a repair if one was
	 * asked for. Returns true if there is now a decision to hand out.
	 */
	public static boolean heroesWaiting( ArrayList<Hero> stalled ) {
		Session s = Session.current;
		if (s == null || finished || frozen) return !inbox.isEmpty();
		for (Hero h : stalled) {
			if (h.curAction != null || h.resting) {
				s.noteNeedsContinue( h );
			} else {
				if (!h.mpLoggedWait) {
					h.mpLoggedWait = true;
					MpLog.add( "hero" + partyIndexOf( h ) + " waits for a command (t" + h.cooldown() + ")" );
				}
				s.noteWaitingForCommand( h );
			}
		}
		if (inbox.isEmpty()) s.snapshotPoint();
		return !inbox.isEmpty();
	}

	/**
	 * Game time that was taken off by Actor.fixTime (on floor changes and repairs). timeBase + Actor.now() is the
	 * same number on every phone, even though each phone's own clock may have been shifted by different amounts.
	 */
	public static volatile float timeBase = 0;

	private static int lastHashBucket = -1;
	/** counts the snapshots that were sent; a check is only compared with the same count on the other phone */
	public static volatile int epoch = 0;

	/**
	 * The phones compare their games every 20 game turns. Using game time (not "number of commands") means both
	 * phones check at exactly the same moment of the game, however late a message arrives.
	 */
	// ------------------------------------------------------------------ per-turn random number trace
	//Every actor turn leaves one entry: game time, who acted, where, and the random generator before > after.
	//When the phones disagree, the first entry that differs says which turn drew a different number of random values.
	private static final java.util.ArrayList<String> trace = new java.util.ArrayList<>();
	private static final java.util.ArrayList<String> traceSiteList = new java.util.ArrayList<>();
	/** The call sites that go with the entries of the trace last handed out by takeTrace (this phone only). */
	public static java.util.ArrayList<String> lastTakenSites = new java.util.ArrayList<>();

	private static Object traceActor;

	public static String traceBefore( Object actor ) {
		if (!active) return null;
		traceActor = actor;
		String who = actor.getClass().getSimpleName();
		int id = -1, pos = -1;
		if (actor instanceof com.shatteredpixel.shatteredpixeldungeon.actors.Actor) {
			id = ((com.shatteredpixel.shatteredpixeldungeon.actors.Actor) actor).id();
		}
		if (actor instanceof com.shatteredpixel.shatteredpixeldungeon.actors.Char) {
			pos = ((com.shatteredpixel.shatteredpixeldungeon.actors.Char) actor).pos;
		}
		com.watabou.utils.Random.traceSites.clear();
		com.watabou.utils.Random.traceCount = 0;
		com.watabou.utils.Random.traceThread = Thread.currentThread();
		return Math.round( (timeBase + com.shatteredpixel.shatteredpixeldungeon.actors.Actor.now()) * 10 ) / 10f
				+ " " + who + "#" + id + "@" + pos + " " + Long.toHexString( com.watabou.utils.Random.baseState() & 0xFFFFFFL );
	}

	public static void traceAfter( String mark ) {
		com.watabou.utils.Random.traceThread = null;
		if (mark == null) return;
		int n = com.watabou.utils.Random.traceCount;
		Object a = traceActor;
		boolean isHero = a instanceof Hero;
		if (n == 0) return; //turns that drew nothing cannot make the phones differ (hero polling is not the same on every phone)
		//also note how long the turn took: when the phones disagree on that, the turn order drifts apart
		String next = a instanceof com.shatteredpixel.shatteredpixeldungeon.actors.Actor
				? " nx" + Math.round( ((com.shatteredpixel.shatteredpixeldungeon.actors.Actor) a).cooldown() * 10 ) / 10f : "";
		String e = mark + ">" + Long.toHexString( com.watabou.utils.Random.baseState() & 0xFFFFFFL ) + " n" + n + next;
		StringBuilder sites = new StringBuilder();
		for (String x : com.watabou.utils.Random.traceSites) sites.append( x ).append( " | " );
		synchronized (trace) {
			trace.add( e );
			traceSiteList.add( sites.toString() );
			if (trace.size() > 3000) { trace.remove( 0 ); traceSiteList.remove( 0 ); }
		}
	}

	/** Returns the entries since the last call and starts a new list. */
	public static String takeTrace() {
		synchronized (trace) {
			StringBuilder sb = new StringBuilder();
			for (String e : trace) sb.append( e ).append( ';' );
			lastTakenSites = new java.util.ArrayList<>( traceSiteList );
			trace.clear();
			traceSiteList.clear();
			return sb.toString();
		}
	}

	/** Describes where two traces first disagree. */
	public static String compareTraces( String mine, String host, java.util.ArrayList<String> mySites ) {
		if (mine == null || host == null) return "(no trace to compare)";
		String[] a = mine.split( ";" ), b = host.split( ";" );
		int n = Math.min( a.length, b.length );
		for (int i = 0; i < n; i++) {
			if (!a[i].equals( b[i] )) {
				StringBuilder sb = new StringBuilder( "first difference at entry " + i + " of " + a.length + "/" + b.length + ":\n" );
				for (int j = Math.max( 0, i - 2 ); j <= Math.min( n - 1, i + 1 ); j++) {
					sb.append( "          mine: " ).append( a[j] ).append( "\n" );
					if (j == i && mySites != null && j < mySites.size()) sb.append( "                my draws: " ).append( mySites.get( j ) ).append( "\n" );
					sb.append( "          host: " ).append( b[j] ).append( "\n" );
				}
				return sb.toString();
			}
		}
		return "same for the first " + n + " entries (mine " + a.length + ", host " + b.length + ")";
	}

	/** old game-time based check: no longer used (phones could land one step apart at a time boundary) */
	public static void checkHashTime() {
	}

	/**
	 * Called the moment a hero picks up a command, before applying it. Every phone has played exactly the same
	 * commands in the same order by then, so the game must look identical everywhere at this point.
	 */
	public static void checkHashAtCommand() {
		Session s = Session.current;
		if (!active || s == null || frozen || restoring) return;
		int n = cmdCounter;
		if (lastHashBucket < 0) {
			//after a floor change or a repair: start counting from here, nothing is compared yet
			lastHashBucket = n / 15;
			return;
		}
		int bucket = n / 15;
		if (bucket == lastHashBucket) return;
		lastHashBucket = bucket;
		s.noteHash( epoch * 10000000 + Dungeon.depth * 100000 + bucket, stateHash() );
	}

	/** call after a level change or a resync, when game time restarts or jumps */
	public static void resetHashClock() {
		lastHashBucket = -1;
		synchronized (trace) { trace.clear(); traceSiteList.clear(); }
	}

	// ------------------------------------------------------------------ trading items between heroes

	public static class Offer {
		public int id;
		public int from;
		public int to;
		public Item item;
	}

	public static final java.util.concurrent.CopyOnWriteArrayList<Offer> offers = new java.util.concurrent.CopyOnWriteArrayList<>();
	private static int nextOfferId = 1;

	/** Screen side: offer one of my items to a teammate. */
	public static void offerItem( int toIndex, Item item ) {
		if (!active || Dungeon.hero.mpDead) return;
		int index = itemIndex( Dungeon.hero, item );
		if (index < 0) return;
		submit( Command.offer( toIndex, index ) );
	}

	public static void replyToOffer( int offerId, boolean accepted ) {
		if (!active || Dungeon.hero.mpDead) return;
		submit( Command.reply( offerId, accepted ) );
	}

	/**
	 * Trading range: the same room (a corridor counts as its own room). Where a floor has no rooms (boss floors,
	 * special levels) or a hero stands in a doorway, being able to see each other counts instead.
	 */
	private static boolean sameRoom( Hero a, Hero b ) {
		if (Dungeon.level.adjacent( a.pos, b.pos ) || a.pos == b.pos) return true;
		if (Dungeon.level instanceof com.shatteredpixel.shatteredpixeldungeon.levels.RegularLevel) {
			com.shatteredpixel.shatteredpixeldungeon.levels.rooms.Room ra =
					((com.shatteredpixel.shatteredpixeldungeon.levels.RegularLevel) Dungeon.level).room( a.pos );
			com.shatteredpixel.shatteredpixeldungeon.levels.rooms.Room rb =
					((com.shatteredpixel.shatteredpixeldungeon.levels.RegularLevel) Dungeon.level).room( b.pos );
			if (ra != null && rb != null) return ra == rb;
		}
		return a.fieldOfView != null && b.pos >= 0 && b.pos < a.fieldOfView.length && a.fieldOfView[b.pos];
	}

	private static void makeOffer( Hero hero, Command c ) {
		Item item = itemAt( hero, c.itemIndex );
		int me = partyIndexOf( hero );
		if (item == null || c.cell < 0 || c.cell >= Dungeon.heroes.size() || c.cell == me) return;
		if (item.isEquipped( hero )) {
			if (hero.isLocalHero()) com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( "Take it off before offering it." );
			return;
		}
		Hero target = Dungeon.heroes.get( c.cell );
		if (target.mpDead || !target.isAlive()) return;
		//trading follows the game's usual rules: hand it over in person, and it takes a moment
		if (!sameRoom( hero, target )) {
			if (hero.isLocalHero()) com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( "Be in the same room as " + nameOf( target ) + " to hand them something." );
			return;
		}
		//one open offer per hero
		for (Offer old : offers) {
			if (old.from == me) offers.remove( old );
		}
		Offer o = new Offer();
		o.id = nextOfferId++;
		o.from = me;
		o.to = c.cell;
		o.item = item;
		offers.add( o );
		com.shatteredpixel.shatteredpixeldungeon.utils.GLog.i( nameOf( hero ) + " offers " + item.name() + " to " + nameOf( target ) + "." );
		//holding it out costs a turn, like dropping it
		hero.spendAndNext( com.shatteredpixel.shatteredpixeldungeon.actors.Actor.TICK );
	}

	private static void answerOffer( Hero hero, Command c ) {
		int me = partyIndexOf( hero );
		Offer found = null;
		for (Offer o : offers) {
			if (o.id == c.cell && o.to == me) found = o;
		}
		if (found == null) return;
		offers.remove( found );
		Hero giver = Dungeon.heroes.get( found.from );
		if (!c.flag) {
			com.shatteredpixel.shatteredpixeldungeon.utils.GLog.i( nameOf( hero ) + " declined the offer." );
			return;
		}
		boolean has = false;
		for (Item i : giver.belongings) {
			if (i == found.item) has = true;
		}
		if (!has || found.item.isEquipped( giver ) || giver.mpDead || !giver.isAlive()) {
			com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( "The offer is no longer possible." );
			return;
		}
		if (!sameRoom( hero, giver )) {
			com.shatteredpixel.shatteredpixeldungeon.utils.GLog.w( nameOf( hero ) + " is too far from " + nameOf( giver ) + " to take it." );
			return;
		}
		Hero previous = Dungeon.simHero;
		Item moved;
		try {
			Dungeon.simHero = giver;
			moved = found.item.detachAll( giver.belongings.backpack );
		} finally {
			Dungeon.simHero = previous;
		}
		if (moved == null) return;
		if (!moved.collect( hero.belongings.backpack )) {
			Dungeon.level.drop( moved, hero.pos );
		}
		com.shatteredpixel.shatteredpixeldungeon.utils.GLog.p( nameOf( hero ) + " received " + moved.name() + " from " + nameOf( giver ) + "." );
		//taking it costs a turn, like picking it up
		hero.spendAndNext( com.shatteredpixel.shatteredpixeldungeon.actors.Actor.TICK );
	}
}
