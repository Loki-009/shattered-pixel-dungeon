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

import com.shatteredpixel.shatteredpixeldungeon.GamesInProgress;
import com.shatteredpixel.shatteredpixeldungeon.SPDSettings;
import com.shatteredpixel.shatteredpixeldungeon.ShatteredPixelDungeon;
import com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroClass;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroLook;
import com.shatteredpixel.shatteredpixeldungeon.scenes.PixelScene;
import com.shatteredpixel.shatteredpixeldungeon.sprites.HeroSprite;
import com.shatteredpixel.shatteredpixeldungeon.ui.RedButton;
import com.shatteredpixel.shatteredpixeldungeon.ui.RenderedTextBlock;
import com.shatteredpixel.shatteredpixeldungeon.ui.Window;
import com.watabou.noosa.ColorBlock;
import com.watabou.noosa.MovieClip;
import com.watabou.noosa.TextureFilm;

/**
 * Makes the player's own character: skin tone, hair style and hair colour. The look is kept whatever class is
 * played, in single player and in multiplayer (other players see it too).
 */
public class WndCharacter extends Window {

	//(never wider than the screen; the window also draws itself smaller if it is too tall, see Window.fitZoom)
	private final int WIDTH = Math.max( 112, Math.min( 136, (int) PixelScene.uiCamera.width - 8 ) );
	private static final int ROW = 16;
	private final int PREVIEW_H = Math.max( 44, Math.min( 70, (int) PixelScene.uiCamera.height - 190 ) );

	//what the preview shows the character wearing
	private static final String[] ARMOUR_NAMES = { "Clothes", "Cloth armour", "Leather", "Mail", "Scale", "Plate", "Class armour" };

	private int skin, style, hair, gender;
	private String name;
	private boolean logName;
	private RedButton nameBtn, genderBtn, logBtn;
	private int armour = 1;
	private int previewClass;

	private MovieClip preview;
	private RenderedTextBlock skinText, styleText, hairText, armourText, classText;

	public WndCharacter() {
		super();

		HeroClass selected = GamesInProgress.selectedClass != null ? GamesInProgress.selectedClass : HeroClass.WARRIOR;
		previewClass = selected.ordinal();
		HeroLook look = HeroLook.decode( SPDSettings.heroLook() );
		if (look == null) look = HeroLook.defaultFor( selected );
		skin = look.skin;
		style = look.style;
		hair = look.hair;
		gender = look.gender >= 0 ? look.gender : HeroLook.defaultGender( selected );
		name = SPDSettings.mpName();
		logName = SPDSettings.logName();

		RenderedTextBlock title = PixelScene.renderTextBlock( "Your character", 9 );
		title.hardlight( TITLE_COLOR );
		title.setPos( (WIDTH - title.width()) / 2f, 2 );
		add( title );

		float y = title.bottom() + 4;

		ColorBlock stage = new ColorBlock( WIDTH, PREVIEW_H, 0x44000000 );
		stage.y = y;
		add( stage );
		preview = new MovieClip();
		add( preview );
		float previewTop = y;
		y += PREVIEW_H + 4;

		skinText = row( y, "Skin", new Runnable() { public void run() { skin = step( skin, -1, HeroLook.SKIN_NAMES.length ); } },
				new Runnable() { public void run() { skin = step( skin, 1, HeroLook.SKIN_NAMES.length ); } } );
		y += ROW;
		styleText = row( y, "Hair", new Runnable() { public void run() { style = step( style, -1, HeroLook.STYLE_NAMES.length ); } },
				new Runnable() { public void run() { style = step( style, 1, HeroLook.STYLE_NAMES.length ); } } );
		y += ROW;
		hairText = row( y, "Colour", new Runnable() { public void run() { hair = step( hair, -1, HeroLook.HAIR_NAMES.length ); } },
				new Runnable() { public void run() { hair = step( hair, 1, HeroLook.HAIR_NAMES.length ); } } );
		y += ROW + 4;

		//who the character is: name (single player and multiplayer), pronoun, and how the event log speaks of you
		nameBtn = new RedButton( "", 6 ) {
			@Override
			protected void onClick() {
				ShatteredPixelDungeon.scene().addToFront( new WndTextInput( "Your name", "", name, 16, false, "OK", "Cancel" ) {
					@Override
					public void onSelect( boolean positive, String text ) {
						String n = Multiplayer.cleanChat( text );
						if (positive && !n.isEmpty()) {
							name = n.length() > 16 ? n.substring( 0, 16 ).trim() : n;
							refresh();
						}
					}
				} );
			}
		};
		nameBtn.setRect( 0, y, WIDTH, ROW - 2 );
		add( nameBtn );
		y += ROW;
		genderBtn = new RedButton( "", 6 ) {
			@Override
			protected void onClick() {
				//he, she, they
				gender = gender == 1 ? 2 : gender == 2 ? 0 : 1;
				refresh();
			}
		};
		genderBtn.setRect( 0, y, WIDTH, ROW - 2 );
		add( genderBtn );
		y += ROW;
		logBtn = new RedButton( "", 6 ) {
			@Override
			protected void onClick() {
				logName = !logName;
				refresh();
			}
		};
		logBtn.setRect( 0, y, WIDTH, ROW - 2 );
		add( logBtn );
		y += ROW + 4;

		RenderedTextBlock seeing = PixelScene.renderTextBlock( "Try it on:", 6 );
		seeing.hardlight( 0xAAAAAA );
		seeing.setPos( 2, y );
		add( seeing );
		y = seeing.bottom() + 2;
		armourText = row( y, "Armour", new Runnable() { public void run() { armour = step( armour, -1, ARMOUR_NAMES.length ); } },
				new Runnable() { public void run() { armour = step( armour, 1, ARMOUR_NAMES.length ); } } );
		y += ROW;
		classText = row( y, "Class", new Runnable() { public void run() { previewClass = step( previewClass, -1, HeroClass.values().length ); } },
				new Runnable() { public void run() { previewClass = step( previewClass, 1, HeroClass.values().length ); } } );
		y += ROW + 4;

		RedButton save = new RedButton( "Save" ) {
			@Override
			protected void onClick() {
				SPDSettings.heroLook( new HeroLook( skin, style, hair, gender ).encode() );
				SPDSettings.mpName( name );
				SPDSettings.logName( logName );
				hide();
			}
		};
		save.setRect( 0, y, WIDTH / 2f - 1, 18 );
		add( save );
		RedButton cancel = new RedButton( "Cancel" ) {
			@Override
			protected void onClick() {
				hide();
			}
		};
		cancel.setRect( WIDTH / 2f + 1, y, WIDTH / 2f - 1, 18 );
		add( cancel );
		y += 20;

		RenderedTextBlock note = PixelScene.renderTextBlock(
				"Your character keeps this look in every class. New runs (and multiplayer rooms you join) use it.", 6 );
		note.maxWidth( WIDTH );
		note.hardlight( 0x999999 );
		note.setPos( 0, y );
		add( note );
		y = note.bottom() + 2;

		resize( WIDTH, (int) Math.ceil( y ) );
		this.previewTop = previewTop;
		refresh();
	}

	private float previewTop;

	private static int step( int v, int d, int n ) {
		return ((v + d) % n + n) % n;
	}

	private RenderedTextBlock row( float y, String name, final Runnable prev, final Runnable next ) {
		RenderedTextBlock label = PixelScene.renderTextBlock( name, 7 );
		label.setPos( 2, y + (ROW - 2 - label.height()) / 2f );
		add( label );
		RedButton left = new RedButton( "<" ) {
			@Override
			protected void onClick() {
				prev.run();
				refresh();
			}
		};
		left.setRect( 40, y, 16, ROW - 2 );
		add( left );
		RedButton right = new RedButton( ">" ) {
			@Override
			protected void onClick() {
				next.run();
				refresh();
			}
		};
		right.setRect( WIDTH - 16, y, 16, ROW - 2 );
		add( right );
		RenderedTextBlock value = PixelScene.renderTextBlock( "", 6 );
		value.setPos( 58, y + 4 );
		add( value );
		return value;
	}

	private void setValue( RenderedTextBlock t, String text ) {
		t.text( text );
		//centred between the two arrows
		float mid = 40 + 16 + (WIDTH - 16 - 56) / 2f;
		t.setPos( mid - t.width() / 2f, t.top() );
		PixelScene.align( t );
	}

	private void refresh() {
		nameBtn.text( "Name: " + name );
		genderBtn.text( "Pronoun: " + HeroLook.GENDER_NAMES[gender] );
		genderBtn.icon( HeroLook.genderImage( gender ) );
		logBtn.text( logName ? "Single player log: uses your name" : "Single player log: says \"you\"" );
		setValue( skinText, HeroLook.SKIN_NAMES[skin] );
		setValue( styleText, HeroLook.STYLE_NAMES[style] );
		setValue( hairText, HeroLook.HAIR_NAMES[hair] );
		setValue( armourText, ARMOUR_NAMES[armour] );
		HeroClass cls = HeroClass.values()[previewClass];
		setValue( classText, cls.title() );

		String sheet = HeroLook.sheet( new HeroLook( skin, style, hair ).encode(), cls );
		preview.texture( sheet );
		TextureFilm film = new TextureFilm( HeroSprite.tiers(), armour, 12, 15 );
		MovieClip.Animation run = new MovieClip.Animation( 10, true );
		run.frames( film, 2, 3, 4, 5, 6, 7 );
		preview.play( run );
		preview.scale.set( 4f );
		preview.x = (WIDTH - 12 * 4) / 2f;
		preview.y = previewTop + (PREVIEW_H - 15 * 4) / 2f;
	}
}
