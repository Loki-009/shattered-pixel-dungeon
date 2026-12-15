/*
 * Shattered Pixel Dungeon multiplayer fork
 * Copyright (C) 2026 contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.shatteredpixel.shatteredpixeldungeon.ui;

import com.shatteredpixel.shatteredpixeldungeon.Dungeon;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero;
import com.shatteredpixel.shatteredpixeldungeon.items.Item;
import com.shatteredpixel.shatteredpixeldungeon.items.bags.Bag;
import com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer;
import com.shatteredpixel.shatteredpixeldungeon.scenes.GameScene;
import com.shatteredpixel.shatteredpixeldungeon.scenes.PixelScene;
import com.shatteredpixel.shatteredpixeldungeon.windows.WndBag;
import com.shatteredpixel.shatteredpixeldungeon.windows.WndOptions;
import com.watabou.noosa.Camera;
import com.watabou.noosa.ColorBlock;
import com.watabou.noosa.ui.Component;

import java.util.ArrayList;
import java.util.HashSet;

/**
 * Small list of the other heroes in the party with their health. Tap one to offer them an item.
 * Also shows offers made to us, and moves the camera to a teammate when our own hero is down.
 */
public class PartyStrip extends Component {

	private static final float WIDTH = 64;
	private static final float ROW = 11;

	private ArrayList<Row> rows;
	private HashSet<Integer> shownOffers;
	private Hero followed;
	private RenderedTextBlock debug;
	private RedButton copyLog;
	private float debugTimer = 0;

	@Override
	protected void createChildren() {
		rows = new ArrayList<>();
		shownOffers = new HashSet<>();
		debug = PixelScene.renderTextBlock( 5 );
		add( debug );
		copyLog = new RedButton( "Copy log", 5 ) {
			@Override
			protected void onClick() {
				com.badlogic.gdx.Gdx.app.getClipboard().setContents( com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpLog.dump() );
				com.shatteredpixel.shatteredpixeldungeon.utils.GLog.i( "Debug log copied. Paste it into the chat." );
			}
		};
		add( copyLog );
		for (Hero h : Dungeon.heroes) {
			if (h == Dungeon.hero) continue;
			Row r = new Row( h );
			rows.add( r );
			add( r );
		}
	}

	@Override
	protected void layout() {
		float y = this.y;
		for (Row r : rows) {
			r.setRect( x, y, WIDTH, ROW - 1 );
			y += ROW;
		}
		debug.maxWidth( 120 );
		debug.setPos( x, y + 2 );
		copyLog.setRect( x, y + 2 + 34, 40, 10 );
		height = y - this.y;
		width = WIDTH;
	}

	@Override
	public void update() {
		super.update();
		Hero me = Dungeon.hero;
		if (me == null) return;

		com.shatteredpixel.shatteredpixeldungeon.multiplayer.Session session = com.shatteredpixel.shatteredpixeldungeon.multiplayer.Session.current;
		if (session != null) session.watchdog();
		debugTimer -= com.watabou.noosa.Game.elapsed;
		if (debugTimer <= 0) {
			debugTimer = 0.5f;
			debug.text( Multiplayer.debugText() );
		}

		int mine = Multiplayer.partyIndexOf( me );
		for (final Multiplayer.Offer o : Multiplayer.offers) {
			if (o.to == mine && !me.mpDead && !shownOffers.contains( o.id )) {
				shownOffers.add( o.id );
				final int id = o.id;
				Hero from = Dungeon.heroes.get( o.from );
				GameScene.show( new WndOptions( "Item offer",
						Multiplayer.nameOf( from ) + " offers you " + o.item.name() + ".",
						"Accept", "Decline" ) {
					@Override
					protected void onSelect( int index ) {
						Multiplayer.replyToOffer( id, index == 0 );
					}
				} );
			}
		}

		if ((me.mpDead || me.mpFell) && Camera.main != null) {
			if (followed == null || !followed.isAlive() || followed.mpFell) {
				followed = null;
				for (Hero h : Dungeon.heroes) {
					if (h != me && h.isAlive() && !h.mpDead && !h.mpFell && h.sprite != null) {
						followed = h;
						break;
					}
				}
				if (followed != null) Camera.main.panFollow( followed.sprite, 5f );
			}
		}
	}

	private static class Row extends Button {

		private final Hero hero;
		private ColorBlock back;
		private ColorBlock bar;
		private RenderedTextBlock label;
		private int shownHP = -1;
		private boolean shownDead;

		Row( Hero hero ) {
			super();
			this.hero = hero;
			refresh();
		}

		@Override
		protected void createChildren() {
			super.createChildren();
			back = new ColorBlock( 1, 1, 0x88000000 );
			add( back );
			bar = new ColorBlock( 1, 1, 0xFFCC0000 );
			add( bar );
			label = PixelScene.renderTextBlock( 5 );
			add( label );
		}

		@Override
		protected void layout() {
			super.layout();
			back.x = x;
			back.y = y;
			back.size( width, height );
			bar.x = x;
			bar.y = y;
			bar.size( 0, height );
			label.setPos( x + 2, y + (height - label.height()) / 2f );
			shownHP = -1;
			refresh();
		}

		private void refresh() {
			if (label == null || hero == null) return;
			boolean dead = hero.mpDead || !hero.isAlive();
			int hp = Math.max( 0, hero.HP );
			if (hp == shownHP && dead == shownDead) return;
			shownHP = hp;
			shownDead = dead;
			label.text( Multiplayer.nameOf( hero ) + (dead ? " (down)" : " " + hp + "/" + hero.HT) );
			float frac = hero.HT <= 0 ? 0 : Math.min( 1f, hp / (float) hero.HT );
			bar.size( Math.max( 0, width * frac ), height );
			bar.color( dead ? 0xFF666666 : 0xFFCC0000 );
		}

		@Override
		public void update() {
			super.update();
			refresh();
		}

		@Override
		protected void onClick() {
			if (Dungeon.hero == null || Dungeon.hero.mpDead || hero.mpDead) return;
			final int target = Multiplayer.partyIndexOf( hero );
			GameScene.show( new WndOptions( Multiplayer.nameOf( hero ),
					"Health: " + Math.max( 0, hero.HP ) + "/" + hero.HT + "\nLevel: " + hero.lvl,
					"Offer an item", "Close" ) {
				@Override
				protected void onSelect( int index ) {
					if (index != 0) return;
					GameScene.selectItem( new WndBag.ItemSelector() {
						@Override
						public String textPrompt() {
							return "Offer which item?";
						}

						@Override
						public Class<? extends Bag> preferredBag() {
							return null;
						}

						@Override
						public boolean itemSelectable( Item item ) {
							return !item.isEquipped( Dungeon.hero );
						}

						@Override
						public void onSelect( Item item ) {
							if (item != null) Multiplayer.offerItem( target, item );
						}
					} );
				}
			} );
		}
	}
}
