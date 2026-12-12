/*
 * Shattered Pixel Dungeon multiplayer fork
 * Copyright (C) 2026 contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.shatteredpixel.shatteredpixeldungeon.levels;

import com.shatteredpixel.shatteredpixeldungeon.Assets;
import com.shatteredpixel.shatteredpixeldungeon.actors.Actor;
import com.shatteredpixel.shatteredpixeldungeon.actors.Char;
import com.shatteredpixel.shatteredpixeldungeon.actors.mobs.Mob;
import com.shatteredpixel.shatteredpixeldungeon.items.potions.PotionOfHealing;
import com.shatteredpixel.shatteredpixeldungeon.levels.features.LevelTransition;

/** A small square room for player versus player duels. No monsters, a few pillars to hide behind. */
public class ArenaLevel extends Level {

	private static final int SIZE = 21;

	{
		color1 = 0x534f3e;
		color2 = 0xb9d661;
	}

	@Override
	public String tilesTex() {
		return Assets.Environment.TILES_SEWERS;
	}

	@Override
	public String waterTex() {
		return Assets.Environment.WATER_SEWERS;
	}

	@Override
	protected boolean build() {
		setSize( SIZE, SIZE );

		for (int y = 1; y < SIZE - 1; y++) {
			for (int x = 1; x < SIZE - 1; x++) {
				map[y * SIZE + x] = Terrain.EMPTY;
			}
		}

		int[][] pillars = {{6, 6}, {14, 6}, {6, 14}, {14, 14}, {10, 5}, {10, 15}, {5, 10}, {15, 10}};
		for (int[] p : pillars) {
			map[p[1] * SIZE + p[0]] = Terrain.WALL;
		}

		//the level needs an entrance, but nobody can use it (see Multiplayer.onTransition)
		int entrance = 10 * SIZE + 10;
		transitions.add( new LevelTransition( this, entrance, LevelTransition.Type.REGULAR_ENTRANCE ) );
		map[entrance] = Terrain.ENTRANCE;

		return true;
	}

	/** Where hero number i of n starts: far apart, in the corners. */
	public int spawnCell( int i, int n ) {
		int[][] corners = {{2, 2}, {SIZE - 3, SIZE - 3}, {SIZE - 3, 2}, {2, SIZE - 3}};
		int[] c = corners[i % corners.length];
		return c[1] * SIZE + c[0];
	}

	@Override
	public Mob createMob() {
		return null;
	}

	@Override
	protected void createMobs() {
	}

	@Override
	public Actor addRespawner() {
		return null;
	}

	@Override
	protected void createItems() {
		//a few healing potions to fight over, in the middle
		int[][] spots = {{9, 9}, {11, 9}, {9, 11}, {11, 11}};
		for (int[] s : spots) {
			drop( new PotionOfHealing(), s[1] * SIZE + s[0] );
		}
	}

	@Override
	public int randomRespawnCell( Char ch ) {
		return entrance();
	}
}
