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
import com.shatteredpixel.shatteredpixeldungeon.actors.Actor;
import com.shatteredpixel.shatteredpixeldungeon.actors.Char;
import com.shatteredpixel.shatteredpixeldungeon.actors.blobs.Blob;
import com.shatteredpixel.shatteredpixeldungeon.actors.buffs.Buff;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero;
import com.shatteredpixel.shatteredpixeldungeon.actors.mobs.Mob;
import com.watabou.utils.Bundle;

import java.util.ArrayList;
import java.util.HashSet;

/**
 * Separate clocks: every hero has its own game time, so one player can walk around while another stands still.
 *
 * - Each hero's clock only moves when that hero acts. A player who does nothing freezes their hero and
 *   everything near it.
 * - Heroes share one clock (play in turns, like the normal game) while a monster is within 2 tiles of both.
 *   When they start sharing, the one who is behind jumps forward to the other, together with its buffs, so
 *   nothing heals, starves or wears off because of the jump.
 * - Every other actor belongs to a clock: buffs to their character, a monster to the nearest hero that can
 *   reach it (or, far from everyone, to the floor clock, which follows the hero who is furthest ahead), a
 *   gas cloud to the nearest hero, anything else to the hero whose turn created it.
 * - Every phone runs the clocks in the same order: one host decision at a time, and after each one every
 *   clock that can move moves until it needs the next decision. So the game stays the same everywhere.
 *
 * Times stay in one number line. A clock is a hero's "now" on it; moving an actor between clocks keeps how
 * long it still has to wait.
 */
public class MpClocks {

	public static final int NONE = -2;  //not assigned yet: its time is taken as it is
	public static final int FLOOR = -1;

	static final int MAX = 4;

	static final float[] heroNow = new float[MAX];
	static float floorNow = 0;
	static final int[] group = new int[MAX];
	static final boolean[] playing = new boolean[MAX];
	static boolean levelStart = true;

	/** the clock of the actor that is acting right now (actors it creates start on it) */
	public static volatile int running = NONE;

	private static String lastGroups = "";

	public static boolean on() {
		return Multiplayer.active && Dungeon.level != null;
	}

	/** Called whenever a floor is (re)loaded. */
	public static void levelLoaded( HashSet<Actor> all ) {
		levelStart = true;
		running = NONE;
		for (Actor a : all) a.mpClk = NONE;
		for (int i = 0; i < MAX; i++) { playing[i] = false; group[i] = i; }
		lastGroups = "";
	}

	/** Actor.fixTime took this much off every actor. */
	public static void shiftAll( float d ) {
		for (int i = 0; i < MAX; i++) heroNow[i] += d;
		floorNow += d;
	}

	public static float nowOf( int clk ) {
		if (clk >= 0 && clk < MAX) return heroNow[clk];
		return floorNow;
	}

	private static boolean sameFrame( int a, int b ) {
		if (a == b) return true;
		if (a >= 0 && b >= 0 && a < MAX && b < MAX) return group[a] == group[b] && playing[a] && playing[b];
		return false;
	}

	/** The "now" an actor's own waits are measured from (the running clock's time for actors on it). */
	public static float frameNow( Actor a, float globalNow ) {
		int c = a.mpClk;
		if (c == NONE || running == NONE || sameFrame( c, running )) return globalNow;
		return nowOf( c );
	}

	/** True if heroes i and j are on the same clock right now. */
	public static boolean sameClock( int i, int j ) {
		if (i < 0 || j < 0 || i >= MAX || j >= MAX || !playing[i] || !playing[j]) return false;
		return group[i] == group[j];
	}

	/** The heroes (party indexes) that share hero idx's clock, not counting idx itself. */
	public static ArrayList<Integer> clockMates( int idx ) {
		ArrayList<Integer> out = new ArrayList<>();
		if (!on() || idx < 0 || idx >= MAX || !playing[idx]) return out;
		for (int j = 0; j < MAX; j++) if (j != idx && playing[j] && group[j] == group[idx]) out.add( j );
		return out;
	}

	public static boolean sharesClock( int idx ) {
		if (idx < 0 || idx >= MAX || !playing[idx]) return false;
		for (int j = 0; j < MAX; j++) if (j != idx && playing[j] && group[j] == group[idx]) return true;
		return false;
	}

	/**
	 * For display only: of the heroes that share hero idx's clock, the party index of the one whose turn comes next
	 * (-1 if idx shares its clock with nobody). Does not change anything in the game.
	 */
	public static int turnOf( int idx ) {
		if (!on() || !sharesClock( idx )) return -1;
		Hero best = null;
		int bestIdx = -1;
		for (int j = 0; j < MAX && j < Dungeon.heroes.size(); j++) {
			if (!playing[j] || group[j] != group[idx]) continue;
			Hero h = Dungeon.heroes.get( j );
			if (h == null || !h.isAlive()) continue;
			if (best == null || before( h, best )) {
				best = h;
				bestIdx = j;
			}
		}
		return bestIdx;
	}

	// ------------------------------------------------------------------ deciding who is on which clock

	private static int idx( Hero h ) {
		ArrayList<Hero> hs = Dungeon.heroes;
		for (int i = 0; i < hs.size() && i < MAX; i++) if (hs.get( i ) == h) return i;
		return -1;
	}

	private static int ownerByPosition( Char ch ) {
		if (ch.pos < 0 || Dungeon.level == null) return FLOOR;
		Char enemy = ch instanceof Mob ? ((Mob) ch).mpEnemy() : null;
		boolean ally = ch.alignment == Char.Alignment.ALLY;
		int best = FLOOR;
		int bestD = Integer.MAX_VALUE;
		ArrayList<Hero> hs = Dungeon.heroes;
		for (int i = 0; i < hs.size() && i < MAX; i++) {
			if (!playing[i]) continue;
			Hero h = hs.get( i );
			int d = Dungeon.level.distance( ch.pos, h.pos );
			//(distance only: a field of view can be refreshed by the screen at a different moment on each phone)
			boolean reach = ally || d <= 8 || enemy == h;
			if (reach && d < bestD) {
				bestD = d;
				best = i;
			}
		}
		return best;
	}

	private static int ownerOfBlob( Blob b ) {
		if (b.volume <= 0 || b.area.isEmpty() || Dungeon.level == null) return FLOOR;
		int w = Dungeon.level.width();
		int best = FLOOR;
		int bestD = Integer.MAX_VALUE;
		ArrayList<Hero> hs = Dungeon.heroes;
		for (int i = 0; i < hs.size() && i < MAX; i++) {
			if (!playing[i]) continue;
			Hero h = hs.get( i );
			int x = h.pos % w, y = h.pos / w;
			int dx = Math.max( 0, Math.max( b.area.left - x, x - (b.area.right - 1) ) );
			int dy = Math.max( 0, Math.max( b.area.top - y, y - (b.area.bottom - 1) ) );
			int d = Math.max( dx, dy );
			if (d <= 8 && d < bestD) {
				bestD = d;
				best = i;
			}
		}
		return best;
	}

	private static int clockOf( Actor a ) {
		if (a instanceof Hero) {
			int i = idx( (Hero) a );
			return i >= 0 && playing[i] ? i : FLOOR;
		}
		if (a instanceof Buff) {
			Char t = ((Buff) a).target;
			return t == null ? FLOOR : clockOf( t );
		}
		if (a instanceof Char) return ownerByPosition( (Char) a );
		if (a instanceof Blob) return ownerOfBlob( (Blob) a );
		int home = a.mpHome;
		return home >= 0 && home < MAX && playing[home] ? home : FLOOR;
	}

	/** How close a monster must be to count as in this hero's fight: 2 tiles, or the reach of its melee weapon. */
	private static int fightRange( Hero h ) {
		int reach = 1;
		try {
			if (h.belongings != null && h.belongings.weapon() != null) reach = h.belongings.weapon().reachFactor( h );
		} catch (RuntimeException ignored) {
		}
		return Math.max( 2, reach );
	}

	private static int find( int[] p, int i ) {
		while (p[i] != i) i = p[i];
		return i;
	}

	private static void union( int[] p, int a, int b ) {
		int ra = find( p, a ), rb = find( p, b );
		if (ra == rb) return;
		if (ra < rb) p[rb] = ra; else p[ra] = rb;
	}

	private static void shiftClock( HashSet<Actor> all, int clk, float d ) {
		if (d == 0) return;
		for (Actor a : all) if (a.mpClk == clk) Actor.mpShift( a, d );
		if (clk >= 0) heroNow[clk] += d;
		else floorNow += d;
	}

	/** Brings every clock and every actor's clock up to date. Called before each pick, on the actor thread. */
	static void refresh( HashSet<Actor> all ) {
		ArrayList<Hero> hs = Dungeon.heroes;
		int n = Math.min( hs.size(), MAX );
		for (int i = 0; i < MAX; i++) {
			boolean was = playing[i];
			Hero h = i < n ? hs.get( i ) : null;
			playing[i] = h != null && h.isAlive() && !h.mpDead && !h.mpLeft && all.contains( h );
			if (playing[i] && !was && !levelStart) {
				//back in the game (revived): starts at the time it was put back in
				heroNow[i] = h.mpClk == NONE || h.mpClk == i ? Actor.mpTimeOf( h ) : nowOf( h.mpClk );
			}
		}

		if (levelStart) {
			levelStart = false;
			//everyone starts the floor at the same moment: whoever arrives "later" is moved back, with its buffs
			float base = Float.MAX_VALUE;
			for (int i = 0; i < n; i++) if (playing[i]) base = Math.min( base, Actor.mpTimeOf( hs.get( i ) ) );
			if (base == Float.MAX_VALUE) base = Actor.now();
			for (int i = 0; i < n; i++) {
				if (!playing[i]) continue;
				Hero h = hs.get( i );
				float d = base - Actor.mpTimeOf( h );
				if (d != 0) {
					Actor.mpShift( h, d );
					for (Buff b : h.buffs()) Actor.mpShift( b, d );
				}
			}
			for (int i = 0; i < MAX; i++) heroNow[i] = base;
			floorNow = base;
			for (int i = 0; i < MAX; i++) group[i] = i;
			for (Actor a : all) a.mpClk = NONE;
		}

		//who shares a clock: heroes with a fighting monster within 2 tiles (or melee reach) of both (in PvP: heroes who see each other)
		int[] p = new int[MAX];
		for (int i = 0; i < MAX; i++) p[i] = i;
		ArrayList<Mob> hostiles = null;
		for (int i = 0; i < n; i++) {
			if (!playing[i]) continue;
			for (int j = i + 1; j < n; j++) {
				if (!playing[j] || find( p, i ) == find( p, j )) continue;
				Hero a = hs.get( i ), b = hs.get( j );
				boolean link = false;
				//an invisible hero plays on alone until it shows itself
				if (a.invisible > 0 || b.invisible > 0) continue;
				int ra = fightRange( a ), rb = fightRange( b );
				if (Multiplayer.hostile( a, b )) {
					link = Dungeon.level.distance( a.pos, b.pos ) <= 8;
				}
				if (!link) {
					if (hostiles == null) {
						hostiles = new ArrayList<>();
						for (Actor x : all) {
							//(a sleeping monster brings nobody together until it wakes up)
							if (x instanceof Mob && ((Mob) x).isAlive() && ((Mob) x).alignment == Char.Alignment.ENEMY
									&& ((Mob) x).state != ((Mob) x).SLEEPING) {
								hostiles.add( (Mob) x );
							}
						}
					}
					for (Mob m : hostiles) {
						//only a monster that is actually fighting: hunting someone, or right next to one of the two
						//(one wandering past, or ignoring the heroes, keeps them on their own clocks)
						int da = Dungeon.level.distance( m.pos, a.pos ), db = Dungeon.level.distance( m.pos, b.pos );
						if (m.state != m.HUNTING && da > 1 && db > 1) continue;
						if (da <= ra && db <= rb) {
							link = true;
							break;
						}
					}
				}
				if (link) union( p, i, j );
			}
		}
		StringBuilder gs = new StringBuilder();
		for (int i = 0; i < MAX; i++) {
			group[i] = playing[i] ? find( p, i ) : i;
			if (i < n) gs.append( playing[i] ? (char) ('a' + group[i]) : '-' );
		}

		//heroes who start sharing a clock meet at the one furthest ahead
		for (int g = 0; g < MAX; g++) {
			if (!playing[g] || group[g] != g) continue;
			float max = -Float.MAX_VALUE;
			int lead = g;
			for (int i = 0; i < MAX; i++) {
				if (playing[i] && group[i] == g && heroNow[i] > max) {
					max = heroNow[i];
					lead = i;
				}
			}
			for (int i = 0; i < MAX; i++) {
				if (playing[i] && group[i] == g && heroNow[i] < max) {
					MpLog.add( "EVENT clocks: hero" + i + " joins hero" + lead + "'s fight, jumping "
							+ (max - heroNow[i]) + " turns ahead" );
					shiftClock( all, i, max - heroNow[i] );
					heroNow[i] = max;
				}
			}
		}

		//the floor clock follows whoever is furthest ahead
		float lead = -Float.MAX_VALUE;
		for (int i = 0; i < MAX; i++) if (playing[i]) lead = Math.max( lead, heroNow[i] );
		if (lead != -Float.MAX_VALUE) {
			if (lead < floorNow) shiftClock( all, FLOOR, lead - floorNow );
			floorNow = lead;
		}

		//every actor onto its clock, keeping how long it still has to wait
		for (Actor a : all) {
			int c = clockOf( a );
			int old = a.mpClk;
			if (old == c) continue;
			if (old != NONE) {
				float d = nowOf( c ) - nowOf( old );
				if (d != 0 && Actor.mpTimeOf( a ) != Float.MAX_VALUE) Actor.mpShift( a, d );
			}
			a.mpClk = c;
		}

		String g = gs.toString();
		if (!g.equals( lastGroups )) {
			if (!lastGroups.isEmpty()) MpLog.add( "EVENT clocks: groups " + lastGroups + " -> " + g + " " + nowsText() );
			lastGroups = g;
		}
	}

	private static String nowsText() {
		StringBuilder sb = new StringBuilder( "[" );
		int n = Math.min( Dungeon.heroes.size(), MAX );
		for (int i = 0; i < n; i++) {
			if (i > 0) sb.append( ' ' );
			sb.append( playing[i] ? String.valueOf( Math.round( heroNow[i] * 10 ) / 10f ) : "-" );
		}
		return sb.append( " f" ).append( Math.round( floorNow * 10 ) / 10f ).append( ']' ).toString();
	}

	/** For the sync check: groups and each hero's clock relative to the floor clock (absolute times differ per phone). */
	public static String hashText() {
		StringBuilder sb = new StringBuilder( lastGroups );
		int n = Math.min( Dungeon.heroes.size(), MAX );
		for (int i = 0; i < n; i++) {
			sb.append( ' ' ).append( playing[i] ? String.valueOf( Math.round( (heroNow[i] - floorNow) * 10 ) / 10f ) : "-" );
		}
		return sb.toString();
	}

	public static String debugText() {
		return "clk " + lastGroups + " " + nowsText();
	}

	// ------------------------------------------------------------------ choosing who acts next

	private static boolean before( Actor a, Actor b ) {
		if (b == null) return true;
		float ta = Actor.mpTimeOf( a ), tb = Actor.mpTimeOf( b );
		if (ta != tb) return ta < tb;
		if (a.actPriority() != b.actPriority()) return a.actPriority() > b.actPriority();
		return a.id() < b.id();
	}

	/** A hero that cannot take its next turn until a command for it arrives. */
	public static boolean waitsForCommand( Hero h ) {
		return h.paralysed <= 0 && h.queuedCommands.isEmpty();
	}

	/**
	 * The next actor to act, or null if every clock waits for a command. Heroes that are waiting are put in
	 * stalled. Decisions the host already made are handed to heroes here, one at a time, in order.
	 */
	public static Actor next( HashSet<Actor> all, ArrayList<Hero> stalled, ArrayList<Hero> idle ) {
		while (true) {
			refresh( all );
			stalled.clear();
			idle.clear();
			Actor floorFirst = null;
			for (Actor a : all) if (a.mpClk == FLOOR && before( a, floorFirst )) floorFirst = a;
			for (int g = 0; g < MAX; g++) {
				if (!playing[g] || group[g] != g) continue;
				Actor best = null;
				for (Actor a : all) {
					int c = a.mpClk;
					if (c >= 0 && c < MAX && playing[c] && group[c] == g && before( a, best )) best = a;
				}
				if (best == null) continue;
				Actor cand = best;
				//things on the floor clock happen as soon as any clock passes them
				if (floorFirst != null && Actor.mpTimeOf( floorFirst ) <= Actor.mpTimeOf( best ) && before( floorFirst, best )) {
					cand = floorFirst;
				}
				if (cand instanceof Hero && waitsForCommand( (Hero) cand )) {
					Hero h = (Hero) cand;
					//stopped outside its own turn: it still has to be told it is waiting (on every phone, before anything else)
					//(only after a walk or rest step: after an item use the screen may be asking for a target, which
					//telling the hero it waits would cancel)
					if (h.curAction == null && !h.resting && !h.mpIdleDone && h.mpWasBusy) idle.add( h );
					stalled.add( h );
					continue;
				}
				return cand;
			}
			if (!idle.isEmpty()) return null;
			//nobody can move: hand out the next decision, if there is one
			if (!Multiplayer.deliverNext()) return null;
		}
	}

	/** Called just before an actor acts: its clock has now reached its time. */
	public static void acting( Actor a ) {
		int c = a.mpClk;
		running = c;
		if (c >= 0 && c < MAX) {
			float t = Actor.mpTimeOf( a );
			for (int i = 0; i < MAX; i++) {
				if (playing[i] && group[i] == group[c] && heroNow[i] < t) heroNow[i] = t;
			}
		}
	}

	// ------------------------------------------------------------------ repairs

	public static void store( Bundle b ) {
		b.put( "hnow", heroNow );
		b.put( "fnow", floorNow );
		b.put( "lstart", levelStart );
		int[] g = new int[MAX];
		System.arraycopy( group, 0, g, 0, MAX );
		b.put( "grp", g );
		boolean[] pl = new boolean[MAX];
		System.arraycopy( playing, 0, pl, 0, MAX );
		b.put( "pl", pl );
		b.put( "lgr", lastGroups );
	}

	public static void restore( Bundle b ) {
		if (!b.contains( "hnow" )) return;
		float[] h = b.getFloatArray( "hnow" );
		System.arraycopy( h, 0, heroNow, 0, Math.min( h.length, MAX ) );
		floorNow = b.getFloat( "fnow" );
		levelStart = b.getBoolean( "lstart" );
		int[] g = b.getIntArray( "grp" );
		if (g != null) System.arraycopy( g, 0, group, 0, Math.min( g.length, MAX ) );
		boolean[] pl = b.getBooleanArray( "pl" );
		if (pl != null) System.arraycopy( pl, 0, playing, 0, Math.min( pl.length, MAX ) );
		lastGroups = b.getString( "lgr" );
		running = NONE;
	}
}
