/*
 * Shattered Pixel Dungeon multiplayer fork
 * Copyright (C) 2026 contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.shatteredpixel.shatteredpixeldungeon.messages;

import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroLook;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Makes the game's English texts about the six classes fit the player's own character:
 * "The Warrior" becomes "The Warrior class", the Huntress is the Hunter for a character called "he" (or "they"),
 * and "he / she / his / her" follow the pronoun chosen in the Character window.
 * Only texts that name a class are touched. Other languages are left alone.
 */
public class HeroText {

	private static final String[] CLASSES = { "warrior", "mage", "rogue", "huntress", "duelist", "cleric" };

	private static final Pattern THE_CLASS = Pattern.compile(
			"\\b([Tt]he) (Warrior|Mage|Rogue|Huntress|Duelist|Cleric)\\b(?!'s)(?! class)" );
	private static final Pattern HUNTRESS = Pattern.compile( "\\b([Hh])untress\\b" );
	private static final Pattern PRONOUN = Pattern.compile(
			"\\b(She|she|He|he|Her|her|Hers|hers|His|his|Him|him|Herself|herself|Himself|himself)\\b" );

	private static final HashSet<String> PREPOSITIONS = new HashSet<>( Arrays.asList(
			"in", "to", "with", "for", "from", "at", "by", "on", "of", "and", "as", "when", "after", "before",
			"into", "while", "up", "down", "back", "out", "or", "but", "if", "so", "then", "than", "over",
			"through", "against", "toward", "towards", "off", "around", "instead" ) );

	private static final HashMap<String, String> cache = new HashMap<>();

	public static String adapt( String s ) {
		if (s == null || s.length() < 4) return s;
		String low = s.toLowerCase();
		boolean has = false;
		for (String c : CLASSES) {
			if (low.contains( c )) { has = true; break; }
		}
		if (!has) return s;
		if (Messages.lang() != Languages.ENGLISH) return s;

		int g = HeroLook.mineGender();
		String key = g + "|" + s;
		synchronized (cache) {
			String done = cache.get( key );
			if (done != null) return done;
		}

		String r = THE_CLASS.matcher( s ).replaceAll( "$1 $2 class" );

		//the Huntress is the Hunter for "he" and "they"
		if (g == 0 || g == 1) {
			Matcher m = HUNTRESS.matcher( r );
			StringBuffer sb = new StringBuffer();
			while (m.find()) m.appendReplacement( sb, m.group( 1 ) + "unter" );
			m.appendTail( sb );
			r = sb.toString();
		}

		if (g == 1 || g == 2) r = pronouns( r, g );

		synchronized (cache) {
			if (cache.size() > 600) cache.clear();
			cache.put( key, r );
		}
		return r;
	}

	private static String pronouns( String r, int g ) {
		Matcher m = PRONOUN.matcher( r );
		StringBuffer sb = new StringBuffer();
		while (m.find()) {
			String w = m.group( 1 );
			String l = w.toLowerCase();
			String to;
			if (g == 1) {
				switch (l) {
					case "she": to = "he"; break;
					case "hers": to = "his"; break;
					case "herself": to = "himself"; break;
					case "her": to = objectPosition( r, m.end() ) ? "him" : "his"; break;
					default: to = l;
				}
			} else {
				switch (l) {
					case "he": to = "she"; break;
					case "his": to = "her"; break;
					case "him": to = "her"; break;
					case "himself": to = "herself"; break;
					default: to = l;
				}
			}
			if (Character.isUpperCase( w.charAt( 0 ) )) to = Character.toUpperCase( to.charAt( 0 ) ) + to.substring( 1 );
			m.appendReplacement( sb, to );
		}
		m.appendTail( sb );
		return sb.toString();
	}

	/** "her" is "him" when nothing it owns follows ("to aid her in combat"), "his" when a noun follows ("her bow"). */
	private static boolean objectPosition( String text, int end ) {
		int i = end;
		while (i < text.length() && text.charAt( i ) == ' ') i++;
		if (i >= text.length() || !Character.isLetter( text.charAt( i ) )) return true;
		int j = i;
		while (j < text.length() && Character.isLetter( text.charAt( j ) )) j++;
		return PREPOSITIONS.contains( text.substring( i, j ).toLowerCase() );
	}
}
