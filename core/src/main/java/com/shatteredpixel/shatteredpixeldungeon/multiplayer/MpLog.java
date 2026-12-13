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

import java.util.ArrayDeque;
import java.util.Locale;

/** The last few hundred things that happened on this phone, so a stuck game can be diagnosed from text. */
public class MpLog {

	private static final int MAX = 600;
	private static final ArrayDeque<String> buf = new ArrayDeque<>();
	private static final long t0 = System.currentTimeMillis();

	public static synchronized void add( String s ) {
		if (buf.size() >= MAX) buf.pollFirst();
		buf.addLast( String.format( Locale.US, "%7.2f %s", (System.currentTimeMillis() - t0) / 1000f, s ) );
	}

	public static synchronized String dump() {
		StringBuilder sb = new StringBuilder();
		sb.append( "== SPD multiplayer log ==\n" );
		sb.append( Multiplayer.debugText() ).append( '\n' );
		for (String line : buf) sb.append( line ).append( '\n' );
		return sb.toString();
	}
}
