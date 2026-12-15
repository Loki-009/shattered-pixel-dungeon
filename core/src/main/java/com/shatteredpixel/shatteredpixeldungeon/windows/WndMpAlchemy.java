/*
 * Shattered Pixel Dungeon multiplayer fork
 * Copyright (C) 2026 contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.shatteredpixel.shatteredpixeldungeon.windows;

import com.shatteredpixel.shatteredpixeldungeon.Dungeon;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero;
import com.shatteredpixel.shatteredpixeldungeon.items.Item;
import com.shatteredpixel.shatteredpixeldungeon.items.LiquidMetal;
import com.shatteredpixel.shatteredpixeldungeon.items.Recipe;
import com.shatteredpixel.shatteredpixeldungeon.items.weapon.missiles.MissileWeapon;
import com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer;
import com.shatteredpixel.shatteredpixeldungeon.scenes.PixelScene;
import com.shatteredpixel.shatteredpixeldungeon.sprites.ItemSprite;
import com.shatteredpixel.shatteredpixeldungeon.sprites.ItemSpriteSheet;
import com.shatteredpixel.shatteredpixeldungeon.ui.RedButton;
import com.shatteredpixel.shatteredpixeldungeon.ui.RenderedTextBlock;
import com.shatteredpixel.shatteredpixeldungeon.ui.Window;
import com.watabou.noosa.Game;

import java.util.ArrayList;

/**
 * Alchemy in multiplayer: a window over the game (the game goes on for everybody else).
 * Picking ingredients only happens on this screen; brewing and energizing travel to every phone as a command
 * (Multiplayer.applyAlchemy), which checks everything again and does the actual work.
 */
public class WndMpAlchemy extends Window {

	private final int WIDTH = Math.max( 108, Math.min( 120, (int) PixelScene.uiCamera.width - 8 ) );
	private static final int SLOT = 30;
	private static final int BTN_H = 18;
	private static final int GAP = 2;

	private final Hero hero;
	//'p' at an alchemy pot, 'k' with the equipped Alchemist's Toolkit, 't' with a toolkit through the Cleric's Trinity
	private final char source;
	private final Item[] slots = new Item[3];
	private final RedButton[] slotBtns = new RedButton[3];
	private final RedButton[] brewBtns = new RedButton[3];
	private RenderedTextBlock energy;
	private RenderedTextBlock hint;
	private RedButton energize;
	private RedButton close;
	private int lastEnergy = -1;

	public WndMpAlchemy( Hero hero, char source ) {
		super();
		this.hero = hero;
		this.source = source;

		RenderedTextBlock title = PixelScene.renderTextBlock( "Alchemy", 9 );
		title.hardlight( TITLE_COLOR );
		title.setPos( (WIDTH - title.width()) / 2f, 2 );
		add( title );

		energy = PixelScene.renderTextBlock( "", 7 );
		add( energy );

		for (int i = 0; i < 3; i++) {
			final int s = i;
			slotBtns[i] = new RedButton( "+" ) {
				@Override
				protected void onClick() {
					if (slots[s] != null) {
						slots[s] = null;
						refresh();
					} else {
						pickIngredient( s );
					}
				}
			};
			add( slotBtns[i] );
		}

		hint = PixelScene.renderTextBlock( "Tap a slot to add an ingredient, tap it again to take it out.", 6 );
		hint.maxWidth( WIDTH );
		add( hint );

		for (int i = 0; i < 3; i++) {
			final int r = i;
			brewBtns[i] = new RedButton( "" ) {
				@Override
				protected void onClick() {
					brew( r );
				}
			};
			add( brewBtns[i] );
		}

		energize = new RedButton( "Turn an item into energy" ) {
			@Override
			protected void onClick() {
				pickEnergize();
			}
		};
		energize.icon( new ItemSprite( ItemSpriteSheet.ENERGY ) );
		add( energize );

		close = new RedButton( "Close" ) {
			@Override
			protected void onClick() {
				hide();
			}
		};
		add( close );

		refresh();
	}

	private ArrayList<Item> preview() {
		ArrayList<Item> list = new ArrayList<>();
		for (Item it : slots) {
			if (it == null) continue;
			Item copy = it.duplicate();
			if (!(it instanceof LiquidMetal || it instanceof MissileWeapon)) copy.quantity( 1 );
			list.add( copy );
		}
		return list;
	}

	//every chosen ingredient is still in the backpack, with enough of it for every slot it is in
	private boolean stillThere() {
		for (int i = 0; i < 3; i++) {
			Item it = slots[i];
			if (it == null) continue;
			if (Multiplayer.itemIndex( hero, it ) < 0) return false;
			int uses = 0;
			for (Item o : slots) if (o == it) uses++;
			if (uses > 1 && (it instanceof LiquidMetal || it instanceof MissileWeapon)) return false;
			if (uses > it.quantity()) return false;
		}
		return true;
	}

	private void refresh() {
		if (!stillThere()) {
			for (int i = 0; i < 3; i++) slots[i] = null;
		}
		lastEnergy = Dungeon.energy;
		int kit = Multiplayer.alchemyKitEnergy( hero, source );
		energy.text( "Energy: " + Dungeon.energy + (kit > 0 ? " + " + kit + " in the toolkit" : "") );

		float y = 16;
		energy.setPos( (WIDTH - energy.width()) / 2f, y );
		y = energy.bottom() + 4;

		float x = (WIDTH - (3 * SLOT + 2 * GAP * 2)) / 2f;
		for (int i = 0; i < 3; i++) {
			RedButton b = slotBtns[i];
			if (slots[i] != null) {
				b.text( "" );
				b.icon( new ItemSprite( slots[i] ) );
			} else {
				b.text( "+" );
				b.icon( null );
			}
			b.setRect( x + i * (SLOT + GAP * 2), y, SLOT, SLOT );
		}
		y += SLOT + 3;

		hint.setPos( 0, y );
		y = hint.bottom() + 4;

		ArrayList<Item> ing = preview();
		ArrayList<Recipe> recipes = ing.isEmpty() ? new ArrayList<Recipe>() : Recipe.findRecipes( ing );
		for (int i = 0; i < 3; i++) {
			RedButton b = brewBtns[i];
			if (i < recipes.size()) {
				Recipe r = recipes.get( i );
				int cost = r.cost( ing );
				Item out = r.sampleOutput( ing );
				b.visible = b.active = true;
				b.text( "Brew " + (out == null ? "?" : Item.class.cast( out ).name()) + (cost > 0 ? " (" + cost + " energy)" : "") );
				if (out != null) b.icon( new ItemSprite( out ) );
				b.enable( cost <= Dungeon.energy + kit );
				b.setRect( 0, y, WIDTH, BTN_H );
				y += BTN_H + GAP;
			} else {
				b.visible = b.active = false;
			}
		}
		if (!ing.isEmpty() && recipes.isEmpty()) {
			brewBtns[0].visible = true;
			brewBtns[0].active = true;
			brewBtns[0].text( "Nothing can be made from these" );
			brewBtns[0].icon( null );
			brewBtns[0].enable( false );
			brewBtns[0].setRect( 0, y, WIDTH, BTN_H );
			y += BTN_H + GAP;
		}

		y += 2;
		energize.setRect( 0, y, WIDTH, BTN_H );
		y += BTN_H + GAP;
		close.setRect( 0, y, WIDTH, BTN_H );
		y += BTN_H;

		resize( WIDTH, (int) y );
	}

	private float sinceCheck = 0;

	@Override
	public void update() {
		super.update();
		sinceCheck += Game.elapsed;
		if (sinceCheck < 0.4f) return;
		sinceCheck = 0;
		//(the game goes on meanwhile: the backpack may be changing at this very moment, so look again next time if so)
		try {
			//the energy (shared by the party) or the backpack may change while this is open
			if (Dungeon.energy != lastEnergy || !stillThere()) refresh();
			//a toolkit or Trinity window closes when that way of brewing is gone (unequipped, used something else...)
			if (source != 'p' && !Multiplayer.alchemyAllowed( hero, source )) hide();
		} catch (RuntimeException ignored) {
		}
	}

	private void pickIngredient( final int slot ) {
		Game.scene().addToFront( WndBag.getBag( new WndBag.ItemSelector() {
			@Override
			public String textPrompt() {
				return "Choose an ingredient";
			}

			@Override
			public boolean itemSelectable( Item item ) {
				if (item.isEquipped( hero ) || !Recipe.usableInRecipe( item )) return false;
				int uses = 0;
				for (Item o : slots) if (o == item) uses++;
				if (uses > 0 && (item instanceof LiquidMetal || item instanceof MissileWeapon)) return false;
				return uses < item.quantity();
			}

			@Override
			public void onSelect( Item item ) {
				if (item == null) return;
				slots[slot] = item;
				refresh();
			}
		} ) );
	}

	private void brew( int recipe ) {
		StringBuilder sb = new StringBuilder().append( source ).append( "|b" );
		for (Item it : slots) {
			if (it == null) continue;
			int idx = Multiplayer.itemIndex( hero, it );
			if (idx < 0) {
				refresh();
				return;
			}
			sb.append( ':' ).append( idx );
		}
		sb.append( '/' ).append( recipe );
		Multiplayer.alchemy( sb.toString() );
		for (int i = 0; i < 3; i++) slots[i] = null;
		refresh();
	}

	private void pickEnergize() {
		Game.scene().addToFront( WndBag.getBag( new WndBag.ItemSelector() {
			@Override
			public String textPrompt() {
				return "Turn which item into energy?";
			}

			@Override
			public boolean itemSelectable( Item item ) {
				return !item.isEquipped( hero ) && item.energyVal() > 0;
			}

			@Override
			public void onSelect( final Item item ) {
				if (item == null) return;
				final int idx = Multiplayer.itemIndex( hero, item );
				if (idx < 0) return;
				if (item.quantity() <= 1) {
					Multiplayer.alchemy( source + "|e:" + idx + "/1" );
					return;
				}
				int one = item.energyVal() / Math.max( 1, item.quantity() );
				Game.scene().addToFront( new WndOptions( new ItemSprite( item ), Item.class.cast( item ).name(),
						"Turn how many into energy?",
						"One (+" + one + ")", "All " + item.quantity() + " (+" + item.energyVal() + ")" ) {
					@Override
					protected void onSelect( int index ) {
						Multiplayer.alchemy( source + "|e:" + idx + "/" + (index == 0 ? 1 : 0) );
					}
				} );
			}
		} ) );
	}
}
