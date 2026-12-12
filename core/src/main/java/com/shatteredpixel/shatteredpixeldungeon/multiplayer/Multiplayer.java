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

import com.shatteredpixel.shatteredpixeldungeon.Dungeon;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero;

/** Global switches and helpers for the multiplayer mode. In a solo game none of this is active. */
public class Multiplayer {

	/** true while a multiplayer room is running on this phone */
	public static volatile boolean active = false;

	/** this phone's player number (0 = host) */
	public static volatile int myPlayerId = 0;

	/**
	 * Heroes that take their actions from their command queue instead of from the screen.
	 * That is every hero we do not control, and, in a multiplayer game, our own hero too
	 * (its commands come back to us through the host so that all phones apply the same ones).
	 */
	public static boolean takesQueuedActions( Hero hero ){
		return active || hero != Dungeon.hero;
	}

}
