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

/**
 * Draws the class banner shown on the hero select screen: a tall cloth banner in the class's colour hanging from a
 * rod against a stone wall, with the class's signature item large and centred on a medallion.
 * Plain Java (no graphics library) so it can be checked anywhere. Returns 800x450 pixels as 0xRRGGBB.
 */
public class BannerArt {

	public static final int W = 800, H = 450;

	// banner geometry
	private static final int CX = 400;
	private static final int HALF = 118;          // half the cloth width
	private static final int TOP = 40;            // where the cloth starts (under the rod)
	private static final int BODY = 352;          // the straight sides end here
	private static final int TIP = 428;           // the tips of the swallow tail
	private static final int NOTCH = 372;         // the middle of the tail's notch

	/** lower edge of the cloth at column x, shrunk by inset */
	private static float bottomAt( float x, float inset ) {
		float d = Math.abs( x - CX ) / HALF;           // 0 centre .. 1 side
		return NOTCH + (TIP - NOTCH) * d - inset * 1.25f;
	}

	/** is (x, y) inside the cloth, shrunk by inset pixels? */
	private static boolean inside( float x, float y, float inset ) {
		if (Math.abs( x - CX ) > HALF - inset) return false;
		if (y < TOP + inset) return false;
		return y <= bottomAt( x, inset );
	}

	private static int rgb( int r, int g, int b ) {
		return (clamp( r ) << 16) | (clamp( g ) << 8) | clamp( b );
	}

	private static int clamp( int v ) {
		return v < 0 ? 0 : Math.min( v, 255 );
	}

	private static int scale( int c, float f ) {
		return rgb( Math.round( ((c >> 16) & 0xFF) * f ), Math.round( ((c >> 8) & 0xFF) * f ), Math.round( (c & 0xFF) * f ) );
	}

	private static int lum( int c ) {
		return (((c >> 16) & 0xFF) * 3 + ((c >> 8) & 0xFF) * 6 + (c & 0xFF)) / 10;
	}

	private static int mix( int a, int b, float t ) {
		return rgb( Math.round( ((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t ),
				Math.round( ((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t ),
				Math.round( (a & 0xFF) * (1 - t) + (b & 0xFF) * t ) );
	}

	/** small stable noise in -1..1 */
	private static float noise( int x, int y ) {
		int h = x * 374761393 + y * 668265263;
		h = (h ^ (h >>> 13)) * 1274126177;
		h ^= h >>> 16;
		return ((h & 0xFFFF) / 32767.5f) - 1f;
	}

	/**
	 * @param cloth, trim, shade, light the class colours
	 * @param item the class item as 16x16 ARGB (alpha in the top byte), or null
	 */
	public static int[] render( int cloth, int trim, int shade, int light, int[] item ) {
		int[] px = new int[W * H];

		// ---- stone wall with a soft glow in the class colour behind the banner
		for (int y = 0; y < H; y++) {
			for (int x = 0; x < W; x++) {
				int row = y / 30;
				int off = (row % 2 == 0) ? 0 : 36;
				int bx = (x + off) % 72;
				boolean mortar = (y % 30 < 2) || (bx < 2);
				float n = noise( (x + off) / 72, row ) * 0.06f + noise( x / 3, y / 3 ) * 0.025f;
				float base = mortar ? 0.55f : 0.9f + n;
				float dx = (x - CX) / 330f, dy = (y - 220) / 250f;
				float glow = Math.max( 0f, 1f - (float) Math.sqrt( dx * dx + dy * dy ) );
				float vig = 1f - 0.5f * ((x - 400) * (x - 400) / 160000f * 0.5f + (y - 225) * (y - 225) / 50625f * 0.35f);
				int wall = rgb( 30, 30, 38 );
				int c = mix( scale( wall, base * Math.max(0.35f, vig) ), scale( cloth, 0.55f * base ), glow * glow * 0.45f );
				px[y * W + x] = c;
			}
		}

		// ---- soft shadow of the banner on the wall
		for (int y = TOP; y < TIP + 20; y++) {
			for (int x = CX - HALF; x < CX + HALF + 24; x++) {
				if (inside( x - 14, y - 10, 0 ) && x >= 0 && x < W && y < H) px[y * W + x] = scale( px[y * W + x], 0.5f );
			}
		}

		// ---- cloth
		for (int y = TOP - 4; y < TIP + 2; y++) {
			for (int x = CX - HALF - 2; x <= CX + HALF + 2; x++) {
				if (!inside( x, y, 0 )) continue;
				float u = (x - (CX - HALF)) / (2f * HALF);         // 0 left .. 1 right
				float fold = (float) Math.sin( u * Math.PI * 4.0 + 0.4 ) * 0.045f;
				float side = u < 0.08f ? 0.10f * (1f - u / 0.08f) : (u > 0.9f ? -0.16f * ((u - 0.9f) / 0.1f) : 0f);
				float vert = 0.07f - 0.14f * (y - TOP) / (float) (TIP - TOP);
				float weave = ((x / 3 + y / 3) % 2 == 0 ? 0.012f : -0.012f) + noise( x, y ) * 0.012f;
				float f = 1f + fold + side + vert + weave;
				int c = f >= 1f ? mix( cloth, light, Math.min( 1f, (f - 1f) * 3f ) ) : mix( cloth, shade, Math.min( 1f, (1f - f) * 3f ) );
				px[y * W + x] = c;
			}
		}

		// ---- trim: a band and a thin line following the edge, and a band under the rod
		for (int y = TOP; y < TIP + 2; y++) {
			for (int x = CX - HALF; x <= CX + HALF; x++) {
				if (!inside( x, y, 0 )) continue;
				boolean band = inside( x, y, 12 ) && !inside( x, y, 19 );
				boolean thin = inside( x, y, 25 ) && !inside( x, y, 27 );
				boolean edge = !inside( x, y, 3 );
				if (band) {
					float shine = 0.88f + 0.12f * (float) Math.sin( (x + y) * 0.09 );
					px[y * W + x] = scale( trim, shine );
				} else if (thin) {
					px[y * W + x] = scale( trim, 0.9f );
				} else if (edge) {
					px[y * W + x] = scale( px[y * W + x], 0.55f );
				}
			}
		}

		// ---- medallion
		final float mx = CX, my = 190;
		final float R = 98;
		for (int y = (int) (my - R - 8); y <= my + R + 8; y++) {
			for (int x = (int) (mx - R - 8); x <= mx + R + 8; x++) {
				float d = (float) Math.sqrt( (x - mx) * (x - mx) + (y - my) * (y - my) );
				if (d > R + 8) continue;
				if (d <= R - 12) {
					// dark inlay with a faint light from the upper left
					float lt = 0.75f + 0.22f * Math.max( 0f, 1f - (float) Math.sqrt( (x - mx + 40) * (x - mx + 40) + (y - my + 40) * (y - my + 40) ) / 120f );
					int inlay = lum( shade ) < 30 ? rgb( 96, 96, 112 ) : shade;
					px[y * W + x] = scale( inlay, lt * 0.8f );
				} else if (d <= R) {
					float shine = 0.85f + 0.15f * (float) Math.sin( (x - y) * 0.08 );
					px[y * W + x] = scale( trim, shine );
				} else if (d <= R + 4) {
					px[y * W + x] = scale( shade, 0.35f );
				} else {
					px[y * W + x] = scale( px[y * W + x], 0.7f );
				}
			}
		}
		// thin inner ring
		for (int y = (int) (my - R); y <= my + R; y++) {
			for (int x = (int) (mx - R); x <= mx + R; x++) {
				float d = (float) Math.sqrt( (x - mx) * (x - mx) + (y - my) * (y - my) );
				if (d >= R - 22 && d <= R - 19) px[y * W + x] = scale( trim, 0.75f );
			}
		}

		// ---- two chevrons under the medallion
		for (int k = 0; k < 2; k++) {
			int ay = 306 + k * 22;
			for (int dx = -70; dx <= 70; dx++) {
				int yv = ay + (int) ((70 - Math.abs( dx )) * 0.45f);
				for (int t = 0; t < 7; t++) {
					int x = CX + dx, y = yv + t;
					if (y > 0 && y < H && inside( x, y, 30 )) px[y * W + x] = scale( trim, 0.8f + 0.2f * (t % 2) );
				}
			}
		}

		// ---- the class item, big, with an outline and a soft drop shadow
		if (item != null) {
			final int S = 9, SZ = 16 * S;
			//centre the drawn part of the sprite, not its 16x16 frame
			int minX = 16, maxX = -1, minY = 16, maxY = -1;
			for (int iy = 0; iy < 16; iy++) {
				for (int ix = 0; ix < 16; ix++) {
					if (((item[iy * 16 + ix] >>> 24) & 0xFF) >= 128) {
						minX = Math.min( minX, ix ); maxX = Math.max( maxX, ix );
						minY = Math.min( minY, iy ); maxY = Math.max( maxY, iy );
					}
				}
			}
			float cxs = maxX < 0 ? 8f : (minX + maxX + 1) / 2f, cys = maxY < 0 ? 8f : (minY + maxY + 1) / 2f;
			final int ox = Math.round( mx - cxs * S ), oy = Math.round( my - cys * S );
			boolean[] mask = new boolean[SZ * SZ];
			for (int y = 0; y < SZ; y++) {
				for (int x = 0; x < SZ; x++) {
					mask[y * SZ + x] = ((item[(y / S) * 16 + (x / S)] >>> 24) & 0xFF) >= 128;
				}
			}
			final int OL = 6;
			// shadow then outline
			for (int y = -OL - 8; y < SZ + OL + 8; y++) {
				for (int x = -OL - 8; x < SZ + OL + 8; x++) {
					int gx = ox + x, gy = oy + y;
					if (gx < 0 || gx >= W || gy < 0 || gy >= H) continue;
					boolean near = false, nearShadow = false;
					for (int dy = -OL; dy <= OL && !near; dy += 1) {
						for (int dx = -OL; dx <= OL; dx += 1) {
							if (dx * dx + dy * dy > OL * OL) continue;
							int sx = x + dx, sy = y + dy;
							if (sx >= 0 && sx < SZ && sy >= 0 && sy < SZ && mask[sy * SZ + sx]) {
								near = true;
								break;
							}
						}
					}
					if (near) {
						px[gy * W + gx] = rgb( 14, 12, 18 );
					} else {
						int sx = x - 9, sy = y - 9;
						if (sx >= 0 && sx < SZ && sy >= 0 && sy < SZ && mask[sy * SZ + sx]) px[gy * W + gx] = scale( px[gy * W + gx], 0.6f );
					}
				}
			}
			for (int y = 0; y < SZ; y++) {
				for (int x = 0; x < SZ; x++) {
					if (mask[y * SZ + x]) px[(oy + y) * W + ox + x] = item[(y / S) * 16 + (x / S)] & 0xFFFFFF;
				}
			}
		}

		// ---- rod, rings, finials
		for (int y = 18; y <= 34; y++) {
			float t = (y - 18) / 16f;
			float lit = 1.05f - 0.55f * Math.abs( t - 0.35f ) * 1.6f;
			for (int x = CX - HALF - 34; x <= CX + HALF + 34; x++) {
				px[y * W + x] = scale( rgb( 150, 100, 52 ), Math.max( 0.4f, lit ) * (0.95f + 0.05f * noise( x / 2, y )) );
			}
		}
		for (int k = -3; k <= 3; k++) {
			int rx = CX + k * 36;
			for (int y = 30; y <= 52; y++) {
				for (int x = rx - 6; x <= rx + 6; x++) {
					if (inside( x, y, 0 ) || y < TOP + 1) {
						boolean hole = Math.abs( x - rx ) <= 2 && y > 36 && y < 48;
						if (!hole && y >= TOP - 4) px[y * W + x] = scale( cloth, 0.55f );
					}
				}
			}
		}
		for (int side = -1; side <= 1; side += 2) {
			float fx = CX + side * (HALF + 40), fy = 26;
			for (int y = (int) fy - 16; y <= fy + 16; y++) {
				for (int x = (int) fx - 16; x <= fx + 16; x++) {
					float d = (float) Math.sqrt( (x - fx) * (x - fx) + (y - fy) * (y - fy) );
					if (d <= 15) {
						float l = 1.15f - d / 26f - ((x - fx) + (y - fy)) / 90f;
						px[y * W + x] = scale( rgb( 236, 188, 64 ), Math.max( 0.45f, l ) );
					}
				}
			}
		}

		// ---- tassels at the tail tips
		for (int side = -1; side <= 1; side += 2) {
			int tx = CX + side * (HALF - 10);
			for (int y = TIP - 4; y < TIP + 6; y++) {
				for (int x = tx - 1; x <= tx + 1; x++) px[y * W + x] = scale( trim, 0.8f );
			}
			for (int y = TIP + 4; y < TIP + 20 && y < H; y++) {
				int w = 2 + (y - TIP - 4) / 3;
				for (int x = tx - w; x <= tx + w; x++) {
					px[y * W + x] = scale( trim, 0.75f + 0.25f * ((x + y) % 3 == 0 ? 1 : 0) );
				}
			}
		}

		return px;
	}
}
