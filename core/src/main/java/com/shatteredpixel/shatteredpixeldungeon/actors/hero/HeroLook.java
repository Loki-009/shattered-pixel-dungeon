/*
 * Shattered Pixel Dungeon multiplayer fork
 * Copyright (C) 2026 contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.shatteredpixel.shatteredpixeldungeon.actors.hero;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Pixmap;
import com.shatteredpixel.shatteredpixeldungeon.SPDSettings;
import com.watabou.gltextures.TextureCache;

/**
 * The player's own character: skin tone, hair style and hair colour, worn whatever class is played.
 *
 * Armour tiers 0 to 5 look the same for every class in the hero sprite sheets; only the head (hair, skin)
 * differs. So a hair style is one of the six heroes' heads, and the skin and hair are recoloured in code.
 * Tier 6 (the class's own armour) comes from the class's sheet, with the same skin and hair colours.
 *
 * A look is saved as "skin.style.hair" (indexes into the lists below). An empty look means the class's own sprite.
 */
public class HeroLook {

	//hair styles: the heads of the six heroes, in HeroClass order
	public static final String[] STYLE_NAMES = {
			"Wild, with beard", "Swept back", "Short", "Tousled", "Long and straight", "Shoulder length" };

	public static final String[] SKIN_NAMES = {
			"As drawn", "Pale", "Light", "Tan", "Brown", "Dark brown", "Deep" };
	//dark, middle and light shade of each tone (index 0, "as drawn", keeps the sheet's own colours)
	private static final int[][] SKIN_RAMPS = {
			null,
			{ 0x9c6e58, 0xe8c0a8, 0xfff0e6 },
			{ 0x855938, 0xb89778, 0xffdabf },
			{ 0x6e4428, 0xb07a50, 0xf0c49a },
			{ 0x4e2c1a, 0x8a5a3c, 0xc89470 },
			{ 0x2e1a12, 0x5e3a30, 0x8a6050 },
			{ 0x1c100c, 0x4a2c26, 0x6e4842 },
	};

	public static final String[] HAIR_NAMES = {
			"As drawn", "Black", "Dark brown", "Brown", "Auburn", "Ginger", "Blond", "Grey", "White", "Blue", "Pink" };
	private static final int[][] HAIR_RAMPS = {
			null,
			{ 0x0a0708, 0x1e171b, 0x3a3034 },
			{ 0x2a160a, 0x4a2a14, 0x70461e },
			{ 0x4a2a10, 0x7a4a1c, 0xae7a3a },
			{ 0x4a120a, 0x8a2a12, 0xc4502a },
			{ 0x752b0e, 0xbe390c, 0xdc7937 },
			{ 0x9e791c, 0xc8ba23, 0xfcf683 },
			{ 0x4a4e52, 0x8a8f94, 0xc6cacd },
			{ 0x6d7477, 0xced1d2, 0xf3f3f4 },
			{ 0x0e2a5a, 0x1e5aa8, 0x5aa0e8 },
			{ 0x6a1a3a, 0xb84a7a, 0xf0a0c8 },
	};

	//the colours each hero sheet uses for skin and for hair (found by comparing the sheets)
	private static final int[] COMMON_SKIN = { 0xffdabf, 0xdcb497, 0xbe7f59, 0xb89778, 0x855938 };
	private static final int[][] SKIN_SETS = {
			COMMON_SKIN, COMMON_SKIN, COMMON_SKIN, COMMON_SKIN,
			{ 0x734e4d, 0x6c4540, 0x5f3a34, 0x4e2e23, 0x351c15, 0x2c1b13 },
			COMMON_SKIN,
	};
	private static final int[][] HAIR_SETS = {
			{ 0x97310d, 0xdc7937, 0xc4703a, 0x752b0e, 0xad693c, 0xbe390c, 0x7e220b },
			{ 0xf3f3f4, 0xced1d2, 0xa6abad, 0xe8e8e9, 0x6d7477, 0xa7acae },
			{ 0xd19b3f, 0xab5e10, 0x85490c, 0x623709, 0xb88837 },
			{ 0xc8ba23, 0xe2da5f, 0xf9ed43, 0x9e791c, 0xfcf683 },
			{ 0x1f131a, 0x190e14, 0x271a23, 0x0f070b },
			{ 0x774b0f, 0x582a0f, 0x8a580f, 0x63400f, 0x753b0f, 0x411e0f, 0x8e560f },
	};

	//the hero sheets: tiers 0-5 are the first 90 rows, tier 6 (class armour) the next 15
	private static final int SHARED_ROWS = 90;
	private static final int CLASS_ROWS_END = 105;

	public int skin;
	public int style;
	public int hair;

	public HeroLook( int skin, int style, int hair ) {
		this.skin = clamp( skin, SKIN_NAMES.length );
		this.style = clamp( style, STYLE_NAMES.length );
		this.hair = clamp( hair, HAIR_NAMES.length );
	}

	private static int clamp( int v, int n ) {
		return v < 0 ? 0 : v >= n ? n - 1 : v;
	}

	public String encode() {
		return skin + "." + style + "." + hair;
	}

	/** null for an empty or broken code (the class's own sprite is used then). */
	public static HeroLook decode( String code ) {
		if (code == null || code.isEmpty()) return null;
		String[] p = code.split( "\\." );
		if (p.length != 3) return null;
		try {
			return new HeroLook( Integer.parseInt( p[0] ), Integer.parseInt( p[1] ), Integer.parseInt( p[2] ) );
		} catch (NumberFormatException e) {
			return null;
		}
	}

	/** This player's character, as saved on this device. */
	public static String mine() {
		return SPDSettings.heroLook();
	}

	/** A look that matches a class's own hero (used until the player makes their own). */
	public static HeroLook defaultFor( HeroClass cls ) {
		return new HeroLook( cls == HeroClass.DUELIST ? 6 : 2, cls.ordinal(), 0 );
	}

	/** The texture to draw a hero of this class with this look. */
	public static String sheet( String code, HeroClass cls ) {
		HeroLook look = decode( code );
		if (look == null) return cls.spritesheet();
		return "look:" + cls.ordinal() + ":" + look.encode();
	}

	// ------------------------------------------------------------------ making the recoloured sheet

	static {
		TextureCache.generator = new TextureCache.Generator() {
			@Override
			public Pixmap make( String key ) {
				return build( key );
			}
		};
	}

	/** Makes sure the texture maker is in place (call once at start-up). */
	public static void init() {
	}

	private static Pixmap build( String key ) {
		if (!key.startsWith( "look:" )) return null;
		String[] p = key.substring( 5 ).split( ":" );
		if (p.length != 2) return null;
		HeroClass cls;
		try {
			cls = HeroClass.values()[Integer.parseInt( p[0] )];
		} catch (Exception e) {
			return null;
		}
		HeroLook look = decode( p[1] );
		if (look == null) return null;

		HeroClass styleCls = HeroClass.values()[Math.min( look.style, HeroClass.values().length - 1 )];
		Pixmap classSheet = new Pixmap( Gdx.files.internal( cls.spritesheet() ) );
		Pixmap styleSheet = new Pixmap( Gdx.files.internal( styleCls.spritesheet() ) );
		int w = classSheet.getWidth(), h = classSheet.getHeight();
		Pixmap out = new Pixmap( w, h, Pixmap.Format.RGBA8888 );
		out.setBlending( Pixmap.Blending.None );
		for (int y = 0; y < h; y++) {
			boolean shared = y < SHARED_ROWS;
			boolean classRows = !shared && y < CLASS_ROWS_END;
			Pixmap src = shared && y < styleSheet.getHeight() ? styleSheet : classSheet;
			int setIdx = shared ? styleCls.ordinal() : cls.ordinal();
			for (int x = 0; x < w; x++) {
				int rgba = x < src.getWidth() ? src.getPixel( x, y ) : 0;
				if ((rgba & 0xFF) != 0 && (shared || classRows)) {
					int rgb = rgba >>> 8;
					int mapped = recolour( rgb, SKIN_SETS[setIdx], SKIN_RAMPS[look.skin] );
					if (mapped == rgb) mapped = recolour( rgb, HAIR_SETS[setIdx], HAIR_RAMPS[look.hair] );
					rgba = (mapped << 8) | (rgba & 0xFF);
				}
				out.drawPixel( x, y, rgba );
			}
		}
		classSheet.dispose();
		styleSheet.dispose();
		return out;
	}

	private static float lum( int rgb ) {
		return 0.299f * ((rgb >> 16) & 0xFF) + 0.587f * ((rgb >> 8) & 0xFF) + 0.114f * (rgb & 0xFF);
	}

	/** If rgb is one of the colours in set, the colour at the same brightness on the ramp; otherwise rgb. */
	private static int recolour( int rgb, int[] set, int[] ramp ) {
		if (ramp == null) return rgb;
		boolean found = false;
		float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
		for (int c : set) {
			if (c == rgb) found = true;
			float l = lum( c );
			min = Math.min( min, l );
			max = Math.max( max, l );
		}
		if (!found) return rgb;
		float t = max > min ? (lum( rgb ) - min) / (max - min) : 0.5f;
		return t < 0.5f ? mix( ramp[0], ramp[1], t * 2f ) : mix( ramp[1], ramp[2], (t - 0.5f) * 2f );
	}

	private static int mix( int a, int b, float t ) {
		int r = Math.round( ((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t );
		int g = Math.round( ((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t );
		int bl = Math.round( (a & 0xFF) * (1 - t) + (b & 0xFF) * t );
		return (r << 16) | (g << 8) | bl;
	}
}
