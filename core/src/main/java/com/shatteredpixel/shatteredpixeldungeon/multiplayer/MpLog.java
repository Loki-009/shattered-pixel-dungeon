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

	static {
		com.watabou.noosa.Game.exceptionHook = new com.watabou.noosa.Game.ExceptionHook() {
			@Override
			public void call( Throwable tr ) {
				recordCrash( tr );
			}
		};
		final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
		Thread.setDefaultUncaughtExceptionHandler( new Thread.UncaughtExceptionHandler() {
			@Override
			public void uncaughtException( Thread thread, Throwable tr ) {
				recordCrash( tr );
				if (previous != null) previous.uncaughtException( thread, tr );
			}
		} );
	}

	/** the error text is kept in a file, so that it can be copied after the game was closed by the crash */
	public static void recordCrash( Throwable tr ) {
		try {
			java.io.StringWriter sw = new java.io.StringWriter();
			tr.printStackTrace( new java.io.PrintWriter( sw ) );
			String text = sw.toString();
			if (text.length() > 6000) text = text.substring( 0, 6000 );
			add( "EVENT CRASH " + text.split( "\n" )[0] );
			if (com.badlogic.gdx.Gdx.files != null) {
				com.badlogic.gdx.Gdx.files.local( "mp_crash.txt" ).writeString( "game time " + System.currentTimeMillis() + "\n" + text + "\n" + lastLines() , false );
			}
		} catch (Throwable ignored) {
		}
	}

	private static synchronized String lastLines() {
		StringBuilder sb = new StringBuilder( "-- last log lines --\n" );
		int skip = Math.max( 0, buf.size() - 60 );
		int i = 0;
		for (String line : buf) if (i++ >= skip) sb.append( line ).append( '\n' );
		return sb.toString();
	}

	private static String savedCrash() {
		try {
			if (com.badlogic.gdx.Gdx.files != null && com.badlogic.gdx.Gdx.files.local( "mp_crash.txt" ).exists()) {
				return com.badlogic.gdx.Gdx.files.local( "mp_crash.txt" ).readString();
			}
		} catch (Throwable ignored) {
		}
		return null;
	}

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
		String crash = savedCrash();
		if (crash != null) sb.append( "-- LAST CRASH --\n" ).append( crash ).append( "-- end of crash --\n" );
		sb.append( "-- important events --\n" );
		for (String line : events) sb.append( line ).append( '\n' );
		sb.append( "-- latest --\n" );
		for (String line : buf) sb.append( line ).append( '\n' );
		return sb.toString();
	}
}
