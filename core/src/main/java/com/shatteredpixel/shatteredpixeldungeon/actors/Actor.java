/*
 * Pixel Dungeon
 * Copyright (C) 2012-2015 Oleg Dolya
 *
 * Shattered Pixel Dungeon
 * Copyright (C) 2014-2026 Evan Debenham
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>
 */

package com.shatteredpixel.shatteredpixeldungeon.actors;

import com.shatteredpixel.shatteredpixeldungeon.Dungeon;
import com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer;
import com.shatteredpixel.shatteredpixeldungeon.Statistics;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero;
import com.shatteredpixel.shatteredpixeldungeon.actors.blobs.Blob;
import com.shatteredpixel.shatteredpixeldungeon.actors.buffs.Buff;
import com.shatteredpixel.shatteredpixeldungeon.actors.mobs.Mob;
import com.shatteredpixel.shatteredpixeldungeon.effects.TargetedCell;
import com.watabou.noosa.Game;
import com.watabou.utils.Bundlable;
import com.watabou.utils.Bundle;
import com.watabou.utils.SparseArray;

import java.util.HashSet;
import java.util.LinkedHashSet;

public abstract class Actor implements Bundlable {
	
	public static final float TICK	= 1f;

	private float time;

	private int id = 0;

	/** multiplayer: which clock this actor runs on (see MpClocks) and which hero's turn created it */
	public int mpClk = com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.NONE;
	public int mpHome = -1;

	public static float mpTimeOf( Actor a ){
		return a.time;
	}

	public static void mpShift( Actor a, float d ){
		a.time += d;
	}

	//(multiplayer: an actor on another hero's clock measures its waits from that clock, not from the one acting)
	private float frameNow(){
		return com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.on()
				? com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.frameNow( this, now ) : now;
	}

	//default priority values for general actor categories
	//note that some specific actors pick more specific values
	//e.g. a buff acting before all normal buffs might have priority BUFF_PRIO + 1
	protected static final int VFX_PRIO    = 100;   //visual effects take priority
	protected static final int HERO_PRIO   = 0;     //positive is before hero, negative after
	protected static final int BLOB_PRIO   = -10;   //blobs act after hero, before mobs
	protected static final int MOB_PRIO    = -20;   //mobs act between buffs and blobs
	protected static final int BUFF_PRIO   = -30;   //buffs act last in a turn
	private static final int   DEFAULT     = -100;  //if no priority is given, act after all else

	//used to determine what order actors act in if their time is equal. Higher values act earlier.
	protected int actPriority = DEFAULT;

	public int actPriority(){
		return actPriority;
	}

	protected abstract boolean act();

	//Always spends exactly the specified amount of time, regardless of time-influencing factors
	protected void spendConstant( float time ){
		this.time += time;
		//if time is very close to a whole number, round to a whole number to fix errors
		float ex = Math.abs(this.time % 1f);
		if (ex < .001f){
			this.time = Math.round(this.time);
		}
	}

	//sends time, but the amount can be influenced
	protected void spend( float time ) {
		spendConstant( time );
	}

	public void spendToWhole(){
		time = (float)Math.ceil(time);
	}
	
	protected void postpone( float time ) {
		float now = frameNow();
		if (this.time < now + time) {
			this.time = now + time;
			//if time is very close to a whole number, round to a whole number to fix errors
			float ex = Math.abs(this.time % 1f);
			if (ex < .001f){
				this.time = Math.round(this.time);
			}
		}
	}
	
	public float cooldown() {
		return time - frameNow();
	}

	public void clearTime() {
		spendConstant(-Actor.now());
		if (this instanceof Char){
			for (Buff b : ((Char) this).buffs()){
				b.spendConstant(-Actor.now());
			}
		}
	}

	public void timeToNow() {
		time = now;
	}

	//used when now is being cleared as a part of static fixTime()
	public void fixTime(float decrement){
		time -= decrement;
	}
	
	protected void diactivate() {
		time = Float.MAX_VALUE;
	}
	
	protected void onAdd() {}
	
	protected void onRemove() {}

	private static final String TIME    = "time";
	private static final String ID      = "id";

	@Override
	public void storeInBundle( Bundle bundle ) {
		bundle.put( TIME, time );
		bundle.put( ID, id );
	}

	@Override
	public void restoreFromBundle( Bundle bundle ) {
		time = bundle.getFloat( TIME );
		int incomingID = bundle.getInt( ID );
		if (Actor.findById(incomingID) == null){
			id = incomingID;
		} else {
			id = nextID++;
		}
	}

	public int id() {
		if (id > 0) {
			return id;
		} else {
			return (id = nextID++);
		}
	}

	// **********************
	// *** Static members ***
	// **********************
	
	//insertion-ordered so every phone iterates actors in the same order (multiplayer needs this)
	private static HashSet<Actor> all = new LinkedHashSet<>();
	private static HashSet<Char> chars = new LinkedHashSet<>();
	private static volatile Actor current;

	private static SparseArray<Actor> ids = new SparseArray<>();
	private static int nextID = 1;

	private static float now = 0;
	
	public static float now(){
		return now;
	}
	
	public static synchronized void clear() {
		
		now = 0;

		all.clear();
		chars.clear();

		ids.clear();
	}

	public static synchronized void fixTime() {
		
		if (all.isEmpty()) return;
		
		float min = Float.MAX_VALUE;
		for (Actor a : all) {
			if (a.time < min) {
				min = a.time;
			}
		}

		//Only pull everything back by whole numbers
		//So that turns always align with a whole number
		min = (int)min;
		for (Actor a : all) {
			a.fixTime(min);
		}
		TargetedCell.fixTime(min);

		if (Dungeon.hero() != null && all.contains( Dungeon.hero() )) {
			Statistics.duration += min;
		}
		//multiplayer: remember how much was taken off, so that game time stays comparable between phones
		Multiplayer.timeBase += min;
		com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.shiftAll( -min );
		now -= min;
	}
	
	public static void init() {
		
		for (Hero h : Dungeon.allHeroes()) {
			if (!h.mpDead && !h.mpFell) add( h );
		}
		
		for (Mob mob : Dungeon.level.mobs) {
			add( mob );
		}

		//mobs need to remember their targets after every actor is added
		for (Mob mob : Dungeon.level.mobs) {
			mob.restoreEnemy();
		}
		
		for (Blob blob : Dungeon.level.blobs.values()) {
			add( blob );
		}

		com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.levelLoaded( all );
		
		current = null;
	}

	private static final String NEXTID = "nextid";

	public static void storeNextID( Bundle bundle){
		bundle.put( NEXTID, nextID );
	}

	public static void restoreNextID( Bundle bundle){
		nextID = bundle.getInt( NEXTID );
	}

	/** multiplayer repair: every actor's exact turn time, so the repaired phone schedules turns like the host */
	public static synchronized void mpStoreTimes( com.watabou.utils.Bundle b ){
		java.util.ArrayList<Actor> list = new java.util.ArrayList<>();
		for (Actor a : all) if (a.id > 0) list.add( a );
		int[] idArr = new int[list.size()];
		float[] timeArr = new float[list.size()];
		for (int i = 0; i < list.size(); i++) {
			idArr[i] = list.get( i ).id;
			timeArr[i] = list.get( i ).time;
		}
		b.put( "tids", idArr );
		b.put( "ttimes", timeArr );
		b.put( "tnow", now );
		int[] clkArr = new int[list.size()];
		for (int i = 0; i < list.size(); i++) clkArr[i] = list.get( i ).mpClk;
		b.put( "tclk", clkArr );
		com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.store( b );
	}

	public static synchronized void mpRestoreTimes( com.watabou.utils.Bundle b ){
		if (!b.contains( "tids" )) return;
		int[] idArr = b.getIntArray( "tids" );
		float[] timeArr = b.getFloatArray( "ttimes" );
		int[] clkArr = b.contains( "tclk" ) ? b.getIntArray( "tclk" ) : null;
		for (int i = 0; i < idArr.length && i < timeArr.length; i++) {
			Actor a = ids.get( idArr[i] );
			if (a != null && all.contains( a )) {
				a.time = timeArr[i];
				if (clkArr != null && i < clkArr.length) a.mpClk = clkArr[i];
			}
		}
		now = b.getFloat( "tnow" );
		com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.restore( b );
	}

	/** multiplayer: a hero that died or left during its own turn can no longer end it (Hero.next needs it alive) */
	public static void mpRelease( Actor a ){
		if (current == a) current = null;
	}

	public static int peekNextID(){
		return nextID;
	}

	public static void setNextID( int id ){
		nextID = id;
	}

	public static void resetNextID(){
		nextID = 1;
	}

	/*protected*/public void next() {
		if (current == this) {
			current = null;
		}
	}

	//used to cancel a prior next call to ensure that acting does not progress while something is happening
	//(which we'll then call next() again at the end of)
	//Currently this is only used to solve a weird interaction between fury and time freeze
	//because fury spends time at the start of the hit chain instead of at the end.
	public void cancelNext(){
		if (current == null){
			current = this;
		}
	}

	public static boolean processing(){
		return current != null;
	}

	public static int curActorPriority() {
		return current != null ? current.actPriority() : HERO_PRIO;
	}
	
	public static boolean keepActorThreadAlive = true;

	/** multiplayer diagnostics: the game thread is inside an actor's turn right now */
	public static volatile Actor mpInAct = null;
	
	/** For the multiplayer debug line: who is acting, and whether it is waiting for an animation. */
	public static Actor currentActor() {
		return current;
	}

	public static String debugCurrent() {
		Actor c = current;
		if (c == null) return "-";
		String s = c.getClass().getSimpleName();
		if (c instanceof Char && ((Char) c).sprite != null && ((Char) c).sprite.isMoving) s += " moving";
		return s;
	}

	public static void process() {
		
		boolean doNext;
		boolean interrupted = false;

		do {
			
			current = null;
			boolean clocks = com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.on();
			boolean retry = false;
			if (clocks && !interrupted && !Game.switchingScene() && !Multiplayer.frozen) {
				//multiplayer: every hero on its own clock (see MpClocks)
				java.util.ArrayList<com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero> stalled = new java.util.ArrayList<>();
				java.util.ArrayList<com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero> idle = new java.util.ArrayList<>();
				synchronized (Actor.class) {
					current = com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.next( all, stalled, idle );
				}
				if (current == null && !idle.isEmpty()) {
					for (com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero h : idle) h.mpBecomeIdle();
					retry = true;
				} else if (current == null) {
					//(outside the lock: the host may decide things for the heroes that wait, which can take a moment)
					retry = Multiplayer.heroesWaiting( stalled );
				}
			} else if (!interrupted && !Game.switchingScene() && !Multiplayer.frozen) {
				float earliest = Float.MAX_VALUE;

				synchronized (Actor.class) {
					for (Actor actor : all) {

						//some actors will always go before others if time is equal.
						//ties on time and priority are broken by actor id, never by hash order,
						//so that every phone in a multiplayer game picks the same actor
						if (actor.time < earliest ||
								actor.time == earliest && (current == null
										|| actor.actPriority() > current.actPriority()
										|| (actor.actPriority() == current.actPriority() && actor.id() < current.id()))) {
							earliest = actor.time;
							current = actor;
						}

					}
				}
			}

			if  (current != null) {

				now = current.time;
				if (clocks) com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.acting( current );
				//multiplayer: the fingerprint of the game is taken here, between two actors, because this is the one
				//moment that is exactly the same on every phone (no actor of the new time span has acted yet)
				Multiplayer.checkHashTime();
				Actor acting = current;

				if (acting instanceof Char && ((Char) acting).sprite != null) {
					// If it's character's turn to act, but its sprite
					// is moving, wait till the movement is over
					try {
						synchronized (((Char)acting).sprite) {
							if (((Char)acting).sprite.isMoving) {
								long w0 = System.currentTimeMillis();
								//(in multiplayer a stuck animation must never freeze the game for good)
								((Char) acting).sprite.wait( Multiplayer.active ? 1500 : 0 );
								long w = System.currentTimeMillis() - w0;
								if (Multiplayer.active && w > 1000) {
									com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpLog.add( "EVENT waited " + w + "ms for "
											+ acting.getClass().getSimpleName() + "#" + acting.id + " to finish moving" );
								}
							}
						}
					} catch (InterruptedException e) {
						interrupted = true;
					}
				}
				
				interrupted = interrupted || Thread.interrupted();
				
				if (interrupted){
					doNext = false;
					current = null;
				} else {
					Dungeon.simThread = Thread.currentThread();
					Dungeon.simHero = Dungeon.contextHeroFor( acting );
					String traceMark = Multiplayer.traceBefore( acting );
					try {
						mpInAct = acting;
						doNext = acting.act();
					} finally {
						mpInAct = null;
						Dungeon.simHero = null;
						Multiplayer.traceAfter( traceMark );
					}
					if (doNext && !Dungeon.anyHeroAlive()) {
						doNext = false;
						current = null;
					}
				}
			} else {
				//(the host just decided something for a waiting hero: carry on right away)
				doNext = retry;
			}

			if (!doNext){
				synchronized (Thread.currentThread()) {
					
					interrupted = interrupted || Thread.interrupted();
					
					if (interrupted){
						current = null;
						interrupted = false;
					}

					//signals to the gamescene that actor processing is finished for now
					Thread.currentThread().notify();
					
					Actor waitingOn = current;
					long w0 = System.currentTimeMillis();
					try {
						Thread.currentThread().wait();
					} catch (InterruptedException e) {
						interrupted = true;
					}
					long w = System.currentTimeMillis() - w0;
					//(heroes waiting for their player are normal; anything else waiting this long is an animation)
					if (Multiplayer.active && w > 2000 && waitingOn != null
							&& !(waitingOn instanceof com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero)) {
						com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpLog.add( "EVENT game waited " + w + "ms on "
								+ waitingOn.getClass().getSimpleName() + "#" + waitingOn.id );
					}
				}
			}

		} while (keepActorThreadAlive);
	}
	
	public static void add( Actor actor ) {
		add( actor, now );
	}
	
	public static void addDelayed( Actor actor, float delay ) {
		add( actor, now + Math.max(delay, 0) );
	}
	
	private static synchronized void add( Actor actor, float time ) {
		
		if (all.contains( actor )) {
			return;
		}

		ids.put( actor.id(),  actor );

		all.add( actor );
		actor.time += time;
		int run = com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.running;
		actor.mpClk = run;
		actor.mpHome = run >= 0 ? run : -1;
		actor.onAdd();
		
		if (actor instanceof Char) {
			Char ch = (Char)actor;
			chars.add( ch );
			for (Buff buff : ch.buffs()) {
				add(buff);
			}
		}
	}
	
	public static synchronized void remove( Actor actor ) {
		
		if (actor != null) {
			all.remove( actor );
			chars.remove( actor );
			actor.onRemove();

			if (actor.id > 0) {
				ids.remove( actor.id );
			}
		}
	}

	//'freezes' a character in time for a specified amount of time
	//USE CAREFULLY! Manipulating time like this is useful for some gameplay effects but is tricky
	public static void delayChar( Char ch, float time ){
		ch.spendConstant(time);
		for (Buff b : ch.buffs()){
			b.spendConstant(time);
		}
	}
	
	public static synchronized Char findChar( int pos ) {
		for (Char ch : chars){
			if (ch.pos == pos)
				return ch;
		}
		return null;
	}

	public static synchronized Actor findById( int id ) {
		return ids.get( id );
	}

	public static synchronized HashSet<Actor> all() {
		return new LinkedHashSet<>(all);
	}

	public static synchronized HashSet<Char> chars() { return new LinkedHashSet<>(chars); }
}
