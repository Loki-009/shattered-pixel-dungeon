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

	//important events are kept for much longer, in their own list
	private static final ArrayDeque<String> events = new ArrayDeque<>();

	public static synchronized void add( String s ) {
		String line = String.format( Locale.US, "%7.2f %s", (System.currentTimeMillis() - t0) / 1000f, s );
		if (buf.size() >= MAX) buf.pollFirst();
		buf.addLast( line );
		if (s.startsWith( "HASH MISMATCH" ) || s.startsWith( "SNAPSHOT" ) || s.startsWith( "RESTORED" ) || s.startsWith( "WATCHDOG" )
				|| s.startsWith( "desync" ) || s.startsWith( "EVENT" )) {
			if (events.size() >= 150) events.pollFirst();
			events.addLast( line );
		}
	}

	public static synchronized String dump() {
		StringBuilder sb = new StringBuilder();
		sb.append( "== SPD multiplayer log ==\n" );
		sb.append( Multiplayer.debugText() ).append( '\n' );
		sb.append( "-- important events --\n" );
		for (String line : events) sb.append( line ).append( '\n' );
		sb.append( "-- latest --\n" );
		for (String line : buf) sb.append( line ).append( '\n' );
		return sb.toString();
	}
}
