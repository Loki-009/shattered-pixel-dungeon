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

import java.util.Arrays;
import java.util.HashSet;

/**
 * Turns a game message written to "you" into one about a named teammate, for the other players' screens:
 * "You feel hungry." -> "Cloud feels hungry.", "The rat bites you." -> "The rat bites Cloud."
 * The first mention uses the name; after that it is "they / them / their".
 * English only: in other languages the message just gets "Name: " in front.
 */
public class MpText {

	private static final HashSet<String> NO_CHANGE = new HashSet<>( Arrays.asList(
			//helper verbs
			"can", "could", "will", "would", "should", "shall", "must", "may", "might", "cannot",
			"can't", "won't", "wouldn't", "couldn't", "shouldn't", "did", "didn't", "had", "hadn't",
			//past tense without -ed
			"found", "felt", "fell", "took", "got", "saw", "heard", "made", "ate", "drank", "broke", "threw",
			"caught", "lost", "left", "gave", "knew", "became", "began", "came", "slept", "woke", "won", "wore",
			"struck", "stole", "spent", "sent", "kept", "held", "was",
			"said", "ran", "sank", "swam", "drew", "grew", "flew", "forgot", "hid", "bit", "fought", "bought",
			"brought", "thought", "taught", "sought", "built", "dealt", "dug", "fled", "led", "met", "paid", "rode",
			"rose", "shook", "shot", "slid", "spoke", "stood", "stuck", "swung", "tore", "understood", "wept",
			"wrote", "hung", "lit", "sat", "spun", "burst", "cost", "quit"
	) );

	private static final HashSet<String> ADVERBS = new HashSet<>( Arrays.asList(
			"now", "also", "still", "already", "just", "suddenly", "quickly", "really", "then", "finally",
			"barely", "nearly", "almost", "slowly", "only", "no", "never", "always", "briefly", "instantly"
	) );

	//words after which a lowercase "you" starts a new clause (it does something, it is not done to)
	private static final HashSet<String> CLAUSE_START = new HashSet<>( Arrays.asList(
			"and", "but", "so", "as", "when", "if", "until", "while", "because", "then", "that", "before",
			"after", "or", "once", "unless", "since", "where", "whether"
	) );

	public static String thirdPerson( String text, String name ) {
		return thirdPerson( text, name, 0 );
	}

	private static final java.util.regex.Pattern SENTENCE_PRONOUN = java.util.regex.Pattern.compile(
			"(^|[.!?]\\s+)(they|he|she|them|him|her|their|his)\\b" );

	private static final String[] SUBJECT = { "they", "he", "she" };
	private static final String[] OBJECT = { "them", "him", "her" };
	private static final String[] POSSESSIVE = { "their", "his", "her" };
	private static final String[] POSSESSIVE_ALONE = { "theirs", "his", "hers" };
	private static final String[] REFLEXIVE = { "themselves", "himself", "herself" };

	/** gender: 0 they, 1 he, 2 she (what the character is called after the first mention of the name) */
	public static String thirdPerson( String text, String name, int gender ) {
		if (text == null || name == null) return text;
		if (gender < 0 || gender > 2) gender = 0;
		//keep the colour marker of the message ("++ ", "-- ", ...)
		String prefix = "";
		if (text.length() >= 3 && text.charAt( 2 ) == ' '
				&& (text.startsWith( "++" ) || text.startsWith( "--" ) || text.startsWith( "**" ) || text.startsWith( "@@" ))) {
			prefix = text.substring( 0, 3 );
			text = text.substring( 3 );
		}
		if (!mentionsYou( text )) return prefix + text;
		if (com.shatteredpixel.shatteredpixeldungeon.messages.Messages.lang()
				!= com.shatteredpixel.shatteredpixeldungeon.messages.Languages.ENGLISH) {
			return prefix + name + ": " + text;
		}
		return prefix + convert( text, name, gender );
	}

	private static boolean mentionsYou( String text ) {
		String l = text.toLowerCase();
		int i = l.indexOf( "you" );
		while (i >= 0) {
			boolean before = i == 0 || !Character.isLetter( l.charAt( i - 1 ) );
			if (before) return true;
			i = l.indexOf( "you", i + 1 );
		}
		return false;
	}

	private static String convert( String text, String name, int g ) {
		StringBuilder out = new StringBuilder();
		boolean named = false;
		boolean pronounStart = false;
		String prevWord = null;
		char prevPunct = '.';
		int i = 0, n = text.length();
		while (i < n) {
			char c = text.charAt( i );
			if (!Character.isLetter( c ) && c != '\'') {
				out.append( c );
				if (!Character.isWhitespace( c )) prevPunct = c;
				i++;
				continue;
			}
			int j = i;
			while (j < n && (Character.isLetter( text.charAt( j ) ) || text.charAt( j ) == '\'')) j++;
			String word = text.substring( i, j );
			String low = word.toLowerCase();
			i = j;

			boolean clause = prevWord == null || prevPunct != 0 || CLAUSE_START.contains( prevWord );

			if (low.equals( "you" ) || low.equals( "you're" ) || low.equals( "you've" ) || low.equals( "you'll" ) || low.equals( "you'd" )) {
				if (low.equals( "you" ) && !clause) {
					//done to you: "bites you"
					if (named && out.length() == 0) pronounStart = true;
					out.append( named ? OBJECT[g] : name );
				} else {
					String subject = named ? SUBJECT[g] : name;
					if (named && out.length() == 0) pronounStart = true;
					if (low.equals( "you're" )) {
						out.append( named ? (g == 0 ? "they're" : SUBJECT[g] + "'s") : name + " is" );
					} else if (low.equals( "you've" )) {
						out.append( named ? (g == 0 ? "they've" : SUBJECT[g] + " has") : name + " has" );
					} else if (low.equals( "you'll" )) {
						out.append( subject ).append( named ? "'ll" : " will" );
					} else if (low.equals( "you'd" )) {
						out.append( subject ).append( named ? "'d" : " would" );
					} else {
						out.append( subject );
						//a name, he or she takes "feels"; "they" takes "feel"
						if (!named || g != 0) i = conjugateNext( text, i, out );
					}
				}
				named = true;
			} else if (low.equals( "your" ) || low.equals( "yours" )) {
				if (named && out.length() == 0) pronounStart = true;
				out.append( named ? (low.equals( "your" ) ? POSSESSIVE[g] : POSSESSIVE_ALONE[g]) : name + "'s" );
				named = true;
			} else if (low.equals( "yourself" )) {
				if (named && out.length() == 0) pronounStart = true;
				out.append( named ? REFLEXIVE[g] : name );
				named = true;
			} else {
				out.append( word );
			}
			prevWord = low;
			prevPunct = 0;
			//(sentence ends reset the clause start)
			if (i < n && (text.charAt( i ) == '.' || text.charAt( i ) == '!' || text.charAt( i ) == '?' || text.charAt( i ) == ',' || text.charAt( i ) == ';' || text.charAt( i ) == ':')) {
				prevWord = null;
			}
		}
		String r = out.toString();
		//a "they" / "he" / "she" that starts a sentence gets a capital letter
		java.util.regex.Matcher m = SENTENCE_PRONOUN.matcher( r );
		StringBuffer sb = new StringBuffer();
		while (m.find()) {
			String w = m.group( 2 );
			m.appendReplacement( sb, m.group( 1 ) + Character.toUpperCase( w.charAt( 0 ) ) + w.substring( 1 ) );
		}
		m.appendTail( sb );
		r = sb.toString();
		return r;
	}

	/** After the name: copies the following words, making the verb fit ("feel" -> "feels"). Returns the new position. */
	private static int conjugateNext( String text, int i, StringBuilder out ) {
		int n = text.length();
		while (true) {
			int ws = i;
			while (i < n && text.charAt( i ) == ' ') i++;
			if (i >= n || !Character.isLetter( text.charAt( i ) )) {
				out.append( text, ws, i );
				return i;
			}
			int j = i;
			while (j < n && (Character.isLetter( text.charAt( j ) ) || text.charAt( j ) == '\'')) j++;
			String word = text.substring( i, j );
			String low = word.toLowerCase();
			out.append( text, ws, i );
			if (ADVERBS.contains( low )) {
				out.append( word );
				i = j;
				continue;
			}
			out.append( thirdPersonVerb( word ) );
			return j;
		}
	}

	static String thirdPersonVerb( String w ) {
		String low = w.toLowerCase();
		switch (low) {
			case "are": return "is";
			case "aren't": return "isn't";
			case "were": return "was";
			case "weren't": return "wasn't";
			case "have": return "has";
			case "haven't": return "hasn't";
			case "do": return "does";
			case "don't": return "doesn't";
			case "go": return "goes";
		}
		if (NO_CHANGE.contains( low ) || low.endsWith( "ed" ) || low.contains( "'" )) return w;
		if (low.endsWith( "s" ) || low.endsWith( "sh" ) || low.endsWith( "ch" ) || low.endsWith( "x" )
				|| low.endsWith( "z" ) || low.endsWith( "o" )) {
			return w + "es";
		}
		if (low.length() > 1 && low.endsWith( "y" ) && "aeiou".indexOf( low.charAt( low.length() - 2 ) ) < 0) {
			return w.substring( 0, w.length() - 1 ) + "ies";
		}
		return w + "s";
	}
}
