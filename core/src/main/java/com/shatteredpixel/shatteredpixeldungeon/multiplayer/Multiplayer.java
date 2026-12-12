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
	}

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
	public static void setupParty() {
		Party p = pendingParty;
		pendingParty = null;
		party = p;

		Badges.reset();
		Dungeon.quickslot.reset();
		Dungeon.heroes = new ArrayList<>();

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

		myPlayerId = p.myIndex;
		active = true;

		Session s = Session.current;
		if (s != null) s.onPartyReady();
	}

	public static void end() {
		active = false;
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
		Session s = Session.current;
		if (s != null) s.sendCommand( c );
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
		submit( Command.exec( index, a ) );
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
						item.execute( hero, c.action );
					}
					break;
			}
		} finally {
			replaying.set( null );
		}
	}

	// ------------------------------------------------------------------ questions asked half way through an action

	private static Hero promptingHero() {
		if (!active) return null;
		return replaying.get();
	}

	public static void sendAnswer( int value ) {
		Session s = Session.current;
		if (s != null) s.sendAnswer( value );
	}

	/** Waits (on the actor thread) for the next answer from this hero's player. */
	public static int awaitAnswer( Hero h ) {
		while (active) {
			try {
				Integer v = h.promptAnswers.poll( 200, TimeUnit.MILLISECONDS );
				if (v != null) return v;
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
		final Hero h = promptingHero();
		if (h == null) return false;

		if (h.isLocalHero()) {
			ShatteredPixelDungeon.runOnRenderThread( new Callback() {
				@Override
				public void call() {
					GameScene.selectCell( new CellSelector.Listener() {
						@Override
						public void onSelect( Integer cell ) {
							sendAnswer( cell == null ? NO_ANSWER : cell );
						}

						@Override
						public String prompt() {
							return listener.prompt();
						}
					} );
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
		final Hero h = promptingHero();
		if (h == null) return false;

		if (h.isLocalHero()) {
			ShatteredPixelDungeon.runOnRenderThread( new Callback() {
				@Override
				public void call() {
					GameScene.selectItem( new WndBag.ItemSelector() {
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
							sendAnswer( item == null ? NO_ANSWER : itemIndex( h, item ) );
						}
					} );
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
		final Hero h = promptingHero();
		if (h == null) return false;

		if (wnd instanceof WndOptions) {
			final WndOptions options = (WndOptions) wnd;
			if (h.isLocalHero()) {
				options.mpPending = true;
				ShatteredPixelDungeon.runOnRenderThread( new Callback() {
					@Override
					public void call() {
						GameScene.show( options );
					}
				} );
			}
			int answer = awaitAnswer( h );
			if (answer == NO_ANSWER) {
				if (h.isLocalHero()) {
					options.mpPending = false;
					ShatteredPixelDungeon.runOnRenderThread( new Callback() {
						@Override
						public void call() {
							options.hide();
						}
					} );
				}
			} else {
				options.mpSelect( answer );
			}
			return true;
		}

		//windows that only inform are shown to the player they belong to
		return !h.isLocalHero();
	}

	/** Called by a window button. Returns true if the choice was sent over the network instead. */
	public static boolean routeOption( WndOptions wnd, int index ) {
		if (!wnd.mpPending) return false;
		wnd.mpPending = false;
		sendAnswer( index );
		return true;
	}

	private static void closePromptsOnScreen() {
		ShatteredPixelDungeon.runOnRenderThread( new Callback() {
			@Override
			public void call() {
				GameScene.cancel();
			}
		} );
	}
}
