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
import com.shatteredpixel.shatteredpixeldungeon.sprites.HeroSprite;
import com.shatteredpixel.shatteredpixeldungeon.windows.WndBag;
import com.shatteredpixel.shatteredpixeldungeon.windows.WndOptions;
import com.watabou.noosa.Camera;
import com.watabou.noosa.ColorBlock;
import com.watabou.noosa.Image;
import com.watabou.noosa.ui.Component;

import java.util.ArrayList;
import java.util.HashSet;

/**
 * The other heroes of the party: portrait, name, level and health. Tap one to offer them an item, or, while
 * spectating, to watch them. Also shows offers made to us.
 */
public class PartyStrip extends Component {

	private static final float WIDTH = 74;
	private static final float ROW = 17;

	private ArrayList<Row> rows;
	private HashSet<Integer> shownOffers;
	private Hero followed;
	private static Hero wanted;

	@Override
	protected void createChildren() {
		rows = new ArrayList<>();
		shownOffers = new HashSet<>();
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
			r.setRect( x, y, WIDTH, ROW - 2 );
			y += ROW;
		}
		height = y - this.y;
		width = WIDTH;
	}

	/** While spectating: watch this teammate. */
	static void watch( Hero h ) {
		wanted = h;
	}

	private static boolean watchable( Hero h ) {
		return h != null && h != Dungeon.hero && h.isAlive() && !h.mpDead && !h.mpFell && !h.mpLeft && h.sprite != null;
	}

	static boolean spectating() {
		Hero me = Dungeon.hero;
		return me != null && (me.mpDead || me.mpFell);
	}

	@Override
	public void update() {
		super.update();
		Hero me = Dungeon.hero;
		if (me == null) return;

		//someone joined the game in progress: a row for them
		if (rows.size() != Math.max( 0, Dungeon.heroes.size() - 1 )) {
			for (Row r : rows) r.killAndErase();
			rows.clear();
			for (Hero h : Dungeon.heroes) {
				if (h == me) continue;
				Row r = new Row( h );
				rows.add( r );
				add( r );
			}
			layout();
		}

		com.shatteredpixel.shatteredpixeldungeon.multiplayer.Session session = com.shatteredpixel.shatteredpixeldungeon.multiplayer.Session.current;
		if (session != null) session.watchdog();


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

		if (spectating() && Camera.main != null) {
			Hero target = followed;
			if (watchable( wanted ) && wanted != followed) target = wanted;
			if (!watchable( target )) {
				target = null;
				for (Hero h : Dungeon.heroes) {
					if (watchable( h )) {
						target = h;
						break;
					}
				}
			}
			if (target != followed) {
				followed = target;
				wanted = target;
				if (followed != null) Camera.main.panFollow( followed.sprite, 5f );
			}
		} else {
			followed = null;
			wanted = null;
		}
		for (Row r : rows) r.watched = r.hero == followed;
	}

	/** The room id of the player controlling this hero, if this phone hosts and may remove them; otherwise -1. */
	private static int kickablePlayerId( Hero h ) {
		com.shatteredpixel.shatteredpixeldungeon.multiplayer.Session s = com.shatteredpixel.shatteredpixeldungeon.multiplayer.Session.current;
		Multiplayer.Party party = Multiplayer.party;
		if (s == null || !s.canKick() || party == null || party.playerIds == null || h == null || h.mpLeft) return -1;
		int idx = Multiplayer.partyIndexOf( h );
		if (idx < 0 || idx >= party.playerIds.length) return -1;
		int pid = party.playerIds[idx];
		return pid == s.myId ? -1 : pid;
	}

	private static void confirmKick( final Hero h ) {
		final int pid = kickablePlayerId( h );
		if (pid < 0) return;
		final String name = Multiplayer.nameOf( h );
		GameScene.show( new WndOptions( "Kick " + name + "?",
				name + " leaves the game and cannot join it again. Their hero leaves with them.", "Kick", "Cancel" ) {
			@Override
			protected void onSelect( int index ) {
				com.shatteredpixel.shatteredpixeldungeon.multiplayer.Session s = com.shatteredpixel.shatteredpixeldungeon.multiplayer.Session.current;
				if (index == 0 && s != null && s.canKick() && kickablePlayerId( h ) == pid) s.kick( pid );
			}
		} );
	}

	private static class Row extends Button {

		private final Hero hero;
		private ColorBlock back;
		private ColorBlock edge;
		private Image avatar;
		private int avatarTier = -1;
		private ColorBlock hpBack;
		private ColorBlock hpBar;
		private RenderedTextBlock name;
		private RenderedTextBlock info;
		private RedButton kick;
		private String shown = "";
		boolean watched = false;

		Row( Hero hero ) {
			super();
			this.hero = hero;
		}

		@Override
		protected void createChildren() {
			super.createChildren();
			back = new ColorBlock( 1, 1, 0xB0101418 );
			add( back );
			edge = new ColorBlock( 1, 1, 0xFF5A5A5A );
			add( edge );
			hpBack = new ColorBlock( 1, 1, 0xFF3A0A0A );
			add( hpBack );
			hpBar = new ColorBlock( 1, 1, 0xFFCC2222 );
			add( hpBar );
			name = PixelScene.renderTextBlock( 6 );
			add( name );
			info = PixelScene.renderTextBlock( 5 );
			add( info );
			//host only: remove this player from the game
			kick = new RedButton( "Kick", 5 ) {
				@Override
				protected void onClick() {
					confirmKick( hero );
				}
			};
			kick.visible = kick.active = false;
			add( kick );
		}

		@Override
		protected void layout() {
			super.layout();
			back.x = x;
			back.y = y;
			back.size( width, height );
			edge.x = x;
			edge.y = y;
			edge.size( 1, height );
			shown = "";
			refresh();
		}

		private void refresh() {
			if (hero == null) return;
			String status = hero.mpLeft ? "left" : hero.mpFell ? "below" : (hero.mpDead || !hero.isAlive()) ? "down" : null;
			int hp = Math.max( 0, hero.HP );
			//on the same clock as us: our turns wait for each other
			boolean shared = status == null && Dungeon.hero != null && com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.on()
					&& com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.sameClock(
							Multiplayer.partyIndexOf( Dungeon.hero ), Multiplayer.partyIndexOf( hero ) );
			boolean canKick = status == null && kickablePlayerId( hero ) >= 0;
			//whose turn is next while heroes share a clock
			int rowIdx = Multiplayer.partyIndexOf( hero );
			boolean turn = status == null && rowIdx >= 0
					&& com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.turnOf( rowIdx ) == rowIdx;
			String key = turn + "|" + status + "|" + hp + "|" + hero.HT + "|" + hero.lvl + "|" + watched + "|" + hero.tier() + "|" + shared + "|" + canKick;
			if (key.equals( shown )) return;
			shown = key;

			//portrait, in the hero's current armor
			if (avatar == null || avatarTier != hero.tier()) {
				if (avatar != null) avatar.killAndErase();
				avatar = HeroSprite.avatar( hero );
				avatarTier = hero.tier();
				float s = Math.min( 1f, (height - 2) / avatar.height );
				avatar.scale.set( s );
				add( avatar );
			}
			avatar.x = x + 2;
			avatar.y = y + (height - avatar.height()) / 2f;
			PixelScene.align( avatar );
			avatar.alpha( status == null ? 1f : 0.4f );

			float tx = x + 2 + 12 + 3;
			name.text( Multiplayer.nameOf( hero ) );
			name.hardlight( watched ? 0xFFFF44 : status == null ? 0xFFFFFF : 0x999999 );
			name.setPos( tx, y + 1 );
			PixelScene.align( name );

			info.text( status != null ? status : turn ? (hero.isLocalHero() ? "your turn" : "next") : shared ? "with you" : "Lv " + hero.lvl );
			info.hardlight( turn ? (hero.isLocalHero() ? 0xFFD860 : 0xDDDDEE) : shared ? 0xFFAA33 : 0xAAAAAA );
			info.setPos( x + width - info.width() - 2, y + 1.5f );
			PixelScene.align( info );

			float barW = x + width - 2 - tx;
			float barY = y + height - 4;
			hpBack.x = tx;
			hpBack.y = barY;
			hpBack.size( barW, 2 );
			float frac = hero.HT <= 0 || status != null ? 0 : Math.min( 1f, hp / (float) hero.HT );
			hpBar.x = tx;
			hpBar.y = barY;
			hpBar.size( Math.max( 0, barW * frac ), 2 );
			//green when healthy, yellow when hurt, red when in danger
			hpBar.color( frac > 0.6f ? 0xFF44BB44 : frac > 0.3f ? 0xFFDDBB22 : 0xFFCC2222 );
			edge.color( watched ? 0xFFFFFF44 : shared ? 0xFFFFAA33 : status == null ? 0xFF44BB44 : 0xFF5A5A5A );

			kick.visible = kick.active = canKick;
			kick.setRect( x + width + 2, y, 20, height );
		}

		@Override
		public void update() {
			super.update();
			refresh();
		}

		@Override
		protected void onClick() {
			if (Dungeon.hero == null) return;
			//spectating: watch this teammate instead
			if (spectating()) {
				if (watchable( hero )) watch( hero );
				return;
			}
			if (Dungeon.hero.mpDead || hero.mpDead || hero.mpFell || hero.mpLeft) return;
			final int target = Multiplayer.partyIndexOf( hero );
			GameScene.show( new WndOptions( Multiplayer.nameOf( hero ),
					"Health: " + Math.max( 0, hero.HP ) + "/" + hero.HT + "\nLevel: " + hero.lvl
							+ (com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks.sameClock(
									Multiplayer.partyIndexOf( Dungeon.hero ), Multiplayer.partyIndexOf( hero ) )
							? "\nIn the same fight as you: you take turns together." : ""),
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
