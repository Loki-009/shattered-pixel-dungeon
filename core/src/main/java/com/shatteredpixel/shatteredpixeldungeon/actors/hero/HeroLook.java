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
	/** how the character is spoken of: 0 they, 1 he, 2 she; -1 as the texts are written (looks saved before this existed) */
	public int gender = -1;

	public static final String[] GENDER_NAMES = { "They", "He", "She" };

	public HeroLook( int skin, int style, int hair ) {
		this.skin = clamp( skin, SKIN_NAMES.length );
		this.style = clamp( style, STYLE_NAMES.length );
		this.hair = clamp( hair, HAIR_NAMES.length );
	}

	public HeroLook( int skin, int style, int hair, int gender ) {
		this( skin, style, hair );
		this.gender = gender < 0 ? -1 : Math.min( gender, 2 );
	}

	/** The pronoun the class's own texts are written with. */
	public static int defaultGender( HeroClass cls ) {
		switch (cls) {
			case HUNTRESS: case DUELIST: return 2;
			case CLERIC: return 0;
			default: return 1;
		}
	}

	/** This player's chosen gender (see gender), -1 if they have not made a character. */
	public static int mineGender() {
		HeroLook look = decode( mine() );
		return look == null ? -1 : look.gender;
	}

	private static int clamp( int v, int n ) {
		return v < 0 ? 0 : v >= n ? n - 1 : v;
	}

	public String encode() {
		return skin + "." + style + "." + hair + (gender >= 0 ? "." + gender : "");
	}

	/** null for an empty or broken code (the class's own sprite is used then). */
	public static HeroLook decode( String code ) {
		if (code == null || code.isEmpty()) return null;
		String[] p = code.split( "\\." );
		if (p.length != 3 && p.length != 4) return null;
		try {
			return new HeroLook( Integer.parseInt( p[0] ), Integer.parseInt( p[1] ), Integer.parseInt( p[2] ),
					p.length == 4 ? Integer.parseInt( p[3] ) : -1 );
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
		return "look:" + cls.ordinal() + ":" + look.skin + "." + look.style + "." + look.hair;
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
		if (key.equals( "icon:ring" )) return ring();
		if (key.startsWith( "icon:banner:" )) return bannerArt( key.charAt( key.length() - 1 ) - '0' );
		if (key.startsWith( "icon:gender:" )) return genderIcon( key.charAt( key.length() - 1 ) - '0' );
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
				int rgba;
				if (classRows) {
					rgba = classArmourPixel( classSheet, styleSheet, x, y, cls, styleCls, look );
				} else {
					rgba = x < src.getWidth() ? src.getPixel( x, y ) : 0;
					if ((rgba & 0xFF) != 0 && shared) rgba = tint( rgba, setIdx, look );
				}
				out.drawPixel( x, y, rgba );
			}
		}
		classSheet.dispose();
		styleSheet.dispose();
		return out;
	}


	/** A small picture for the gender choice: 1 male sign, 2 female sign, 0 a plain ring. */
	public static com.watabou.noosa.Image genderImage( int g ) {
		return new com.watabou.noosa.Image( "icon:gender:" + Math.max( 0, Math.min( g, 2 ) ) );
	}

	/** The ring drawn under the hero whose turn it is (white, tinted in code). */
	private static Pixmap ring() {
		final int w = 20, h = 9;
		Pixmap pm = new Pixmap( w, h, Pixmap.Format.RGBA8888 );
		pm.setBlending( Pixmap.Blending.None );
		float cx = (w - 1) / 2f, cy = (h - 1) / 2f, rx = w / 2f - 0.5f, ry = h / 2f - 0.5f;
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				float dx = (x - cx) / rx, dy = (y - cy) / ry;
				float d = (float) Math.sqrt( dx * dx + dy * dy );
				if (d <= 1f && d >= 0.62f) pm.drawPixel( x, y, 0xFFFFFFFF );
				else if (d < 0.62f) pm.drawPixel( x, y, 0xFFFFFF44 );
			}
		}
		return pm;
	}

	private static Pixmap genderIcon( int g ) {
		final int n = 11;
		Pixmap pm = new Pixmap( n, n, Pixmap.Format.RGBA8888 );
		pm.setBlending( Pixmap.Blending.None );
		int col = g == 1 ? 0x7ec8ffff : g == 2 ? 0xff9bd2ff : 0xe8e8e8ff;
		float cx = g == 1 ? 4f : 5f, cy = g == 1 ? 6f : g == 2 ? 4f : 5f;
		float r = g == 0 ? 3.9f : 3.3f;
		for (int y = 0; y < n; y++) {
			for (int x = 0; x < n; x++) {
				float d = (float) Math.sqrt( (x - cx) * (x - cx) + (y - cy) * (y - cy) );
				if (d <= r && d >= r - 1.15f) pm.drawPixel( x, y, col );
			}
		}
		if (g == 1) {
			for (int i = 0; i < 4; i++) pm.drawPixel( 6 + i, 4 - i, col );
			for (int i = 5; i <= 9; i++) pm.drawPixel( i, 0, col );
			for (int i = 0; i <= 4; i++) pm.drawPixel( 9, i, col );
			pm.drawPixel( 8, 1, col );
		} else if (g == 2) {
			for (int i = 8; i <= 10; i++) pm.drawPixel( 5, i, col );
			for (int i = 3; i <= 7; i++) pm.drawPixel( i, 9, col );
		} else {
			pm.drawPixel( 5, 5, col );
		}
		return pm;
	}


	// ------------------------------------------------------------------ class banners (replace the old hero portraits)

	//per class (HeroClass order): cloth, trim, shade, light, signature item
	private static final int[][] BANNER_COLOURS = {
			{ 0xE6E6EA, 0x40424C, 0xB4B6C0, 0xF8F8FA },   //Warrior: white
			{ 0xB22222, 0xF0D878, 0x7C1414, 0xD84040 },   //Mage: red
			{ 0x24242C, 0xA8A8BC, 0x101016, 0x3C3C48 },   //Rogue: black
			{ 0x2E8A3A, 0xE8DC98, 0x1C5A26, 0x48B054 },   //Huntress: green
			{ 0x6C2CA4, 0xE4C8FF, 0x46186E, 0x8C48C8 },   //Duelist: purple
			{ 0xD8A820, 0x5C3A10, 0xA07810, 0xF0C840 },   //Cleric: gold
	};

	private static int bannerItem( int cls ) {
		switch (cls) {
			case 0: return com.shatteredpixel.shatteredpixeldungeon.sprites.ItemSpriteSheet.SEAL;
			case 1: return com.shatteredpixel.shatteredpixeldungeon.sprites.ItemSpriteSheet.MAGES_STAFF;
			case 2: return com.shatteredpixel.shatteredpixeldungeon.sprites.ItemSpriteSheet.ARTIFACT_CLOAK;
			case 3: return com.shatteredpixel.shatteredpixeldungeon.sprites.ItemSpriteSheet.SPIRIT_BOW;
			case 4: return com.shatteredpixel.shatteredpixeldungeon.sprites.ItemSpriteSheet.RAPIER;
			default: return com.shatteredpixel.shatteredpixeldungeon.sprites.ItemSpriteSheet.ARTIFACT_TOME;
		}
	}

	private static int scaleRgb( int rgb, float f ) {
		int r = Math.min( 255, Math.round( ((rgb >> 16) & 0xFF) * f ) );
		int g = Math.min( 255, Math.round( ((rgb >> 8) & 0xFF) * f ) );
		int b = Math.min( 255, Math.round( (rgb & 0xFF) * f ) );
		return (r << 16) | (g << 8) | b;
	}

	/**
	 * A hanging banner in the class's colour with its signature item, drawn as chunky pixel art on a dark backdrop.
	 * Made as 800x450, the size of the old hero art, so the class screen lays it out exactly as before.
	 */
	private static Pixmap bannerArt( int cls ) {
		cls = Math.max( 0, Math.min( cls, BANNER_COLOURS.length - 1 ) );
		final int W = 100, H = 57, UP = 8;
		int[] c = BANNER_COLOURS[cls];
		final int cloth = c[0], trim = c[1], shade = c[2], light = c[3];
		int[] px = new int[W * H];

		//backdrop: dark, with a soft glow in the class colour behind the banner and a pillar at each side
		for (int y = 0; y < H; y++) {
			for (int x = 0; x < W; x++) {
				float dx = (x - 50) / 50f, dy = (y - 26) / 30f;
				float glow = Math.max( 0f, 1f - (float) Math.sqrt( dx * dx * 0.7f + dy * dy ) );
				int v = scaleRgb( cloth, (0.07f + 0.16f * glow * glow) * (1f - 0.35f * y / H) );
				if ((x >= 5 && x < 11) || (x >= 89 && x < 95)) v = scaleRgb( 0x3a3a40, 0.55f + 0.1f * ((x * 7 + y) % 3) / 3f );
				px[y * W + x] = v;
			}
		}

		final int bx0 = 36, bx1 = 63, top = 4, bodyEnd = 44, tail = 10;
		//shadow
		for (int y = top; y < bodyEnd + tail + 1; y++) {
			for (int x = bx0; x <= bx1; x++) {
				if (!bannerInside( x, y, bx0, bx1, bodyEnd )) continue;
				int sx = x + 3, sy = y + 2;
				if (sx < W && sy < H) px[sy * W + sx] = scaleRgb( px[sy * W + sx], 0.45f );
			}
		}
		//cloth
		for (int y = top; y < bodyEnd + tail + 1; y++) {
			for (int x = bx0; x <= bx1; x++) {
				if (!bannerInside( x, y, bx0, bx1, bodyEnd )) continue;
				int v = cloth;
				if (x - bx0 < 3) v = mix( cloth, light, 0.5f );
				else if (bx1 - x < 5) v = mix( cloth, shade, 0.35f + 0.1f * (5 - (bx1 - x)) );
				if (x == bx0 + 8 || x == bx1 - 8) v = mix( v, shade, 0.22f );
				if (x == bx0 || x == bx1 || y == top) v = mix( v, shade, 0.65f );
				px[y * W + x] = v;
			}
		}
		//trim: a band under the rod and a line down each side
		for (int y = top + 1; y <= top + 2; y++) for (int x = bx0 + 1; x < bx1; x++) px[y * W + x] = trim;
		for (int y = top + 3; y <= bodyEnd; y++) {
			px[y * W + bx0 + 3] = trim;
			px[y * W + bx1 - 3] = trim;
		}
		for (int x = bx0 + 3; x <= bx1 - 3; x++) px[bodyEnd * W + x] = trim;
		//two chevrons below the emblem
		for (int k = 0; k < 2; k++) {
			int ay = 30 + k * 5;
			for (int i = 0; i <= 6; i++) {
				px[(ay + i) * W + 44 + i] = trim;
				px[(ay + i) * W + 55 - i] = trim;
			}
		}
		//emblem: the class's signature item on a disc
		final float ecx = 49.5f, ecy = 20.5f;
		for (int y = 8; y < 34; y++) {
			for (int x = 36; x < 64; x++) {
				float d = (float) Math.sqrt( (x - ecx) * (x - ecx) + (y - ecy) * (y - ecy) );
				if (d <= 11.5f && d >= 10.2f) px[y * W + x] = trim;
				else if (d < 10.2f) px[y * W + x] = scaleRgb( shade, 0.8f );
			}
		}
		try {
			Pixmap items = new Pixmap( Gdx.files.internal( com.shatteredpixel.shatteredpixeldungeon.Assets.Sprites.ITEMS ) );
			int id = bannerItem( cls );
			int sx = (id % 16) * 16, sy = (id / 16) * 16;
			for (int iy = 0; iy < 16; iy++) {
				for (int ix = 0; ix < 16; ix++) {
					int rgba = items.getPixel( sx + ix, sy + iy );
					if ((rgba & 0xFF) < 128) continue;
					px[(13 + iy) * W + 42 + ix] = rgba >>> 8;
				}
			}
			items.dispose();
		} catch (RuntimeException e) {
			//(no item picture: the empty disc stays)
		}
		//rod with a gold knob at each end
		for (int x = 31; x <= 68; x++) {
			px[1 * W + x] = 0x9a7040;
			px[2 * W + x] = 0x6B4A2A;
		}
		for (int y = 0; y <= 3; y++) {
			for (int x = 29; x <= 30; x++) px[y * W + x] = 0xE0B83A;
			for (int x = 69; x <= 70; x++) px[y * W + x] = 0xE0B83A;
		}

		Pixmap out = new Pixmap( 800, 450, Pixmap.Format.RGBA8888 );
		out.setBlending( Pixmap.Blending.None );
		for (int oy = 0; oy < 450; oy++) {
			int ly = Math.min( H - 1, oy / UP );
			for (int ox = 0; ox < 800; ox++) {
				int lx = Math.min( W - 1, ox / UP );
				out.drawPixel( ox, oy, (px[ly * W + lx] << 8) | 0xFF );
			}
		}
		return out;
	}

	/** Banner shape: a straight body, ending in a swallow tail. */
	private static boolean bannerInside( int x, int y, int bx0, int bx1, int bodyEnd ) {
		if (x < bx0 || x > bx1) return false;
		if (y <= bodyEnd) return true;
		int r = y - bodyEnd - 1;
		if (r >= 10) return false;
		float gap = r * 1.4f;
		return Math.abs( x - 49.5f ) > gap;
	}

	//tier 6 is this many rows below tier 5 in a hero sheet
	private static final int TIER_ROWS = 15;

	//colours the class armour itself uses for hair-like parts (the Huntress' armour has blue hair drawn into it)
	private static final int[][] ARMOUR_HAIR = {
			{}, {}, {},
			{ 0x014966, 0x1288a1, 0x106f93, 0x013055, 0x011e3d, 0x1388a1 },
			{}, {},
	};

	private static boolean isIn( int[] set, int rgb ) {
		for (int c : set) if (c == rgb) return true;
		return false;
	}

	/** Recolours a pixel's skin and hair colours (from the given hero's set) with the look's tones. */
	private static int tint( int rgba, int setIdx, HeroLook look ) {
		if ((rgba & 0xFF) == 0) return 0;
		int rgb = rgba >>> 8;
		int mapped = recolour( rgb, SKIN_SETS[setIdx], SKIN_RAMPS[look.skin] );
		if (mapped == rgb) mapped = recolour( rgb, HAIR_SETS[setIdx], HAIR_RAMPS[look.hair] );
		return (mapped << 8) | (rgba & 0xFF);
	}

	/**
	 * One pixel of the class armour rows. The player's own head is worn over the class's armour:
	 * pixels the armour did not change (compared with the plain tier 5 outfit) show the chosen head, and so do
	 * the armour's own hair-like parts; hoods, masks and everything else the armour draws stay as drawn.
	 */
	private static int classArmourPixel( Pixmap cs, Pixmap ss, int x, int y, HeroClass cls, HeroClass styleCls, HeroLook look ) {
		int c6 = x < cs.getWidth() ? cs.getPixel( x, y ) : 0;
		int c5 = x < cs.getWidth() ? cs.getPixel( x, y - TIER_ROWS ) : 0;
		int s5 = x < ss.getWidth() && y - TIER_ROWS < ss.getHeight() ? ss.getPixel( x, y - TIER_ROWS ) : 0;
		if ((c6 & 0xFF) == 0) c6 = 0;
		if ((c5 & 0xFF) == 0) c5 = 0;
		if ((s5 & 0xFF) == 0) s5 = 0;

		if (c6 != 0 && isIn( ARMOUR_HAIR[cls.ordinal()], c6 >>> 8 )) {
			int sRgb = s5 >>> 8;
			boolean styleHead = s5 != 0 && (isIn( SKIN_SETS[styleCls.ordinal()], sRgb ) || isIn( HAIR_SETS[styleCls.ordinal()], sRgb ));
			return styleHead ? tint( s5, styleCls.ordinal(), look ) : 0;
		}
		if (c6 == c5) {
			return tint( s5, styleCls.ordinal(), look );
		}
		return tint( c6, cls.ordinal(), look );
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
