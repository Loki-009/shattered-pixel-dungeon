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

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;
import com.shatteredpixel.shatteredpixeldungeon.SPDSettings;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroClass;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroLook;
import com.shatteredpixel.shatteredpixeldungeon.journal.LoreBook;
import com.shatteredpixel.shatteredpixeldungeon.scenes.PixelScene;
import com.shatteredpixel.shatteredpixeldungeon.ui.RedButton;
import com.shatteredpixel.shatteredpixeldungeon.ui.RenderedTextBlock;
import com.shatteredpixel.shatteredpixeldungeon.ui.ScrollPane;
import com.shatteredpixel.shatteredpixeldungeon.ui.Window;
import com.watabou.noosa.Game;
import com.watabou.noosa.Image;
import com.watabou.noosa.ui.Component;

/** A class's lore book: the story of its first hero, a page at a time, ending with the hero's portrait. */
public class WndLore extends Window {

	private final int WIDTH = Math.max( 112, Math.min( 140, (int) PixelScene.uiCamera.width - 8 ) );
	private final int PANE_H = Math.max( 50, Math.min( 100, (int) PixelScene.uiCamera.height - 110 ) );
	private static final int BTN_H = 16;

	private final HeroClass cls;
	private int page = 0;

	private final RenderedTextBlock title, head, counter;
	private final ScrollPane pane;
	private RenderedTextBlock text;
	private final RedButton prev, next, save, close;
	private Image portrait;

	public WndLore( HeroClass cls ) {
		super();
		this.cls = cls;
		//open on the newest page the player has
		for (int p = LoreBook.PAGES - 1; p > 0; p--) {
			if (LoreBook.unlocked( cls, p )) {
				page = p;
				break;
			}
		}

		title = PixelScene.renderTextBlock( LoreBook.bookName( cls ), 9 );
		title.hardlight( TITLE_COLOR );
		add( title );
		head = PixelScene.renderTextBlock( 6 );
		head.hardlight( 0xAAAAAA );
		add( head );

		prev = new RedButton( "<" ) {
			@Override
			protected void onClick() {
				page = (page + LoreBook.PAGES - 1) % LoreBook.PAGES;
				refresh();
			}
		};
		add( prev );
		next = new RedButton( ">" ) {
			@Override
			protected void onClick() {
				page = (page + 1) % LoreBook.PAGES;
				refresh();
			}
		};
		add( next );
		counter = PixelScene.renderTextBlock( 7 );
		add( counter );

		pane = new ScrollPane( new Component() );
		add( pane );
		text = PixelScene.renderTextBlock( 6 );
		pane.content().add( text );

		save = new RedButton( "Save portrait to gallery" ) {
			@Override
			protected void onClick() {
				savePortrait();
			}
		};
		add( save );
		close = new RedButton( "Close" ) {
			@Override
			protected void onClick() {
				hide();
			}
		};
		add( close );

		refresh();
	}

	private String className() {
		HeroLook look = HeroLook.decode( SPDSettings.heroLook() );
		int gender = look != null && look.gender >= 0 ? look.gender : HeroLook.defaultGender( cls );
		if (cls == HeroClass.HUNTRESS && gender != 2) return "Hunter";
		return cls.title();
	}

	private void refresh() {
		boolean open = LoreBook.unlocked( cls, page );
		boolean isPortrait = page == LoreBook.PORTRAIT;

		title.maxWidth( WIDTH );
		title.setPos( (WIDTH - title.width()) / 2f, 2 );
		head.text( className() + " lore - " + LoreBook.unlockedCount( cls ) + " of " + LoreBook.PAGES + " pages open" );
		head.maxWidth( WIDTH );
		head.setPos( (WIDTH - head.width()) / 2f, title.bottom() + 2 );

		float y = head.bottom() + 4;
		prev.setRect( 0, y, 20, BTN_H );
		next.setRect( WIDTH - 20, y, 20, BTN_H );
		counter.text( "Page " + (page + 1) + " of " + LoreBook.PAGES );
		counter.setPos( (WIDTH - counter.width()) / 2f, y + (BTN_H - counter.height()) / 2f );
		y += BTN_H + 4;

		if (portrait != null) {
			portrait.killAndErase();
			portrait = null;
		}

		String name = isPortrait ? "The old " + className().toLowerCase() : LoreBook.title( cls, page );
		String body;
		if (isPortrait) {
			body = open ? LoreBook.heroName( cls ) + ", as the book last saw them."
					: "Locked. " + LoreBook.hint( cls, page );
		} else if (open) {
			body = LoreBook.body( cls, page );
		} else {
			body = "Locked.\n\n" + LoreBook.hint( cls, page );
			name = "???";
		}

		float paneTop = y;
		float paneH;
		if (isPortrait) {
			portrait = new Image( cls.splashArt() );
			float s = WIDTH / portrait.width();
			portrait.scale.set( s );
			portrait.x = 0;
			portrait.y = y;
			if (!open) portrait.hardlight( 0.06f, 0.06f, 0.09f );
			add( portrait );
			paneTop = y + portrait.height() * s + 2;
			paneH = 22;
		} else {
			paneH = PANE_H;
		}

		pane.content().remove( text );
		text.killAndErase();
		text = PixelScene.renderTextBlock( 6 );
		pane.content().add( text );
		text.maxWidth( WIDTH - 6 );
		text.text( (isPortrait ? "" : name + "\n\n") + body );
		text.setPos( 2, 0 );
		float textH = text.height() + 4;
		pane.content().setSize( WIDTH, textH );
		float shown = Math.min( paneH, Math.max( 12, textH ) );
		pane.setRect( 0, paneTop, WIDTH, shown );
		pane.scrollTo( 0, 0 );
		y = paneTop + shown + 4;

		save.visible = save.active = isPortrait && open;
		if (save.visible) {
			save.setRect( 0, y, WIDTH, BTN_H );
			y += BTN_H + 2;
		}
		close.setRect( 0, y, WIDTH, BTN_H );
		y += BTN_H;
		resize( WIDTH, (int) y );
	}

	private void savePortrait() {
		String msg;
		try {
			Pixmap pm = new Pixmap( Gdx.files.internal( cls.splashArt() ) );
			FileHandle tmp = Gdx.files.local( "lore_portrait.png" );
			PixmapIO.writePNG( tmp, pm );
			pm.dispose();
			byte[] bytes = tmp.readBytes();
			tmp.delete();
			String where = Game.platform.savePicture( bytes, "SPD " + cls.title() + " portrait" );
			msg = where != null ? "Saved to " + where + "." : "This device cannot save pictures from the game.";
		} catch (Exception e) {
			msg = "Could not save the picture.";
		}
		Game.scene().addToFront( new WndMessage( msg ) );
	}
}
