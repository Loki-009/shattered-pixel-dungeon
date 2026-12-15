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

	private static final Pattern CLASS_WORD = Pattern.compile( "\\b(?i:warrior|mage|rogue|huntress|duelist|cleric)\\b" );
	private static final Pattern THE_CLASS = Pattern.compile(
			"\\b([Tt]he) (Warrior|Mage|Rogue|Huntress|Duelist|Cleric)\\b(?!'s)(?! class)" );
	private static final Pattern HUNTRESS = Pattern.compile( "\\b([Hh])untress\\b" );
	private static final Pattern PRONOUN = Pattern.compile(
			"\\b(She|she|He|he|Her|her|Hers|hers|His|his|Him|him|Herself|herself|Himself|himself)\\b" );

	private static final HashSet<String> PREPOSITIONS = new HashSet<>( Arrays.asList(
			"in", "to", "with", "for", "from", "at", "by", "on", "of", "and", "as", "when", "after", "before",
			"into", "while", "up", "down", "back", "out", "or", "but", "if", "so", "then", "than", "over",
			"through", "against", "toward", "towards", "off", "around", "instead" ) );

	private static final HashSet<String> GIVING_VERBS = new HashSet<>( Arrays.asList(
			"help", "helps", "helping", "aid", "aids", "aiding", "let", "lets", "letting", "allow", "allows", "allowing",
			"give", "gives", "giving", "grant", "grants", "granting", "protect", "protects", "protecting", "follow",
			"follows", "reveal", "reveals", "show", "shows", "save", "saves", "tell", "tells", "warn", "warns" ) );

	private static final HashMap<String, String> cache = new HashMap<>();

	private static final Pattern THE_HERO = Pattern.compile( "\\b[Tt]he hero\\b(?! (?:class|classes|level|levels))" );
	private static final Pattern CALLED_HERO = Pattern.compile( "(^|[.!?,]\\s+|\\bpsst,? |\\bhey,? |\\bhello,? )hero\\b(?=\\s*[!,.?])", Pattern.CASE_INSENSITIVE );

	/** Texts that say "the hero", or call out to "hero", say the character's name instead (English only). */
	private static String named( String s ) {
		if (s.length() < 4 || (s.indexOf( "hero" ) < 0 && s.indexOf( "Hero" ) < 0 && s.indexOf( "HERO" ) < 0)) return s;
		if (Messages.lang() != Languages.ENGLISH) return s;
		String name = com.shatteredpixel.shatteredpixeldungeon.SPDSettings.mpName();
		String r = THE_HERO.matcher( s ).replaceAll( Matcher.quoteReplacement( name ) );
		r = CALLED_HERO.matcher( r ).replaceAll( "$1" + Matcher.quoteReplacement( name ) );
		return r;
	}

	public static String adapt( String s ) {
		if (s == null || s.length() < 4) return s;
		s = named( s );
		//(whole words only: "damage" is not the Mage)
		if (!CLASS_WORD.matcher( s ).find()) return s;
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
					case "her": to = objectPosition( r, m.start(), m.end() ) ? "him" : "his"; break;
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
	private static boolean objectPosition( String text, int start, int end ) {
		//after a verb that takes someone ("help her scout", "grants her a burst") it is the object
		int k = start;
		while (k > 0 && text.charAt( k - 1 ) == ' ') k--;
		int b = k;
		while (b > 0 && Character.isLetter( text.charAt( b - 1 ) )) b--;
		if (b < k && GIVING_VERBS.contains( text.substring( b, k ).toLowerCase() )) return true;
		int i = end;
		while (i < text.length() && text.charAt( i ) == ' ') i++;
		if (i >= text.length() || !Character.isLetter( text.charAt( i ) )) return true;
		int j = i;
		while (j < text.length() && Character.isLetter( text.charAt( j ) )) j++;
		return PREPOSITIONS.contains( text.substring( i, j ).toLowerCase() );
	}
}
