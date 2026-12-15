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

import com.watabou.utils.Bundle;

/** One thing a player asked their hero to do. Every phone carries it out in the same order. */
public class Command {

	public static final int HANDLE = 1; //tap on a cell: move, attack, pick up, take stairs...
	public static final int REST   = 2; //wait (flag = keep resting)
	public static final int SEARCH = 3; //search (flag = on purpose)
	public static final int EXEC   = 4; //use an item (itemIndex + action)
	public static final int OFFER  = 5; //offer an item to a teammate (cell = party index of the teammate, itemIndex)
	public static final int PASS   = 8; //do nothing for one turn (decided by the host for idle heroes)
	public static final int LEAVE  = 11; //this hero's player disconnected: the hero leaves the game
	public static final int TALENT = 10; //spend a talent point (action = talent name, cell = tier)
	public static final int UI     = 9; //a press on a window/list that game logic opened (cell = its number, itemIndex = button/item/cell, action = btn/back/sel/cell)
	public static final int REPLY  = 6; //answer an offer (cell = offer id, flag = accepted)
	public static final int VOTE = 15; //answer the stairs vote (cell = vote number, flag = yes)
	public static final int JOIN = 14; //a player joins the game in progress or comes back (cell unused, itemIndex = player id, action = name + "\n" + class)
	public static final int ALCHEMY = 13; //brew or energize at an alchemy pot (action = what, see Multiplayer.applyAlchemy)
	public static final int CONTINUE = 12; //go ahead with the next step of a walk or rest (decided by the host)

	/** Commands that replace what the hero is busy doing (like a tap mid-walk in the normal game). */
	public static boolean interrupts( int type ) {
		return type != UI && type != TALENT && type != LEAVE && type != CONTINUE && type != VOTE;
	}

	public static Command alchemy( String spec ) {
		Command c = new Command();
		c.type = ALCHEMY;
		c.action = spec;
		return c;
	}

	public static Command join( int playerId, String name, int cls, String look ) {
		Command c = new Command();
		c.type = JOIN;
		c.itemIndex = playerId;
		c.action = (name == null ? "player" : name.replace( '\n', ' ' )) + "\n" + cls
				+ "\n" + (look == null ? "" : look.replace( '\n', ' ' ));
		return c;
	}

	public static Command vote( int voteId, boolean yes ) {
		Command c = new Command();
		c.type = VOTE;
		c.cell = voteId;
		c.flag = yes;
		return c;
	}

	public static Command cont() {
		Command c = new Command();
		c.type = CONTINUE;
		return c;
	}

	public int type;
	public int cell = -1;
	public int itemIndex = -1;
	public boolean flag = false;
	public String action = "";

	public static Command handle( int cell ) {
		Command c = new Command();
		c.type = HANDLE;
		c.cell = cell;
		return c;
	}

	public static Command rest( boolean flag ) {
		Command c = new Command();
		c.type = REST;
		c.flag = flag;
		return c;
	}

	public static Command search( boolean flag ) {
		Command c = new Command();
		c.type = SEARCH;
		c.flag = flag;
		return c;
	}

	public static Command exec( int itemIndex, String action ) {
		Command c = new Command();
		c.type = EXEC;
		c.itemIndex = itemIndex;
		c.action = action == null ? "" : action;
		return c;
	}

	public static Command pass() {
		Command c = new Command();
		c.type = PASS;
		return c;
	}

	public static Command offer( int toIndex, int itemIndex ) {
		Command c = new Command();
		c.type = OFFER;
		c.cell = toIndex;
		c.itemIndex = itemIndex;
		return c;
	}

	public static Command leave() {
		Command c = new Command();
		c.type = LEAVE;
		return c;
	}

	public static Command talent( String name, int tier ) {
		Command c = new Command();
		c.type = TALENT;
		c.cell = tier;
		c.action = name;
		return c;
	}

	public static Command ui( int uiSeq, int value, String kind ) {
		Command c = new Command();
		c.type = UI;
		c.cell = uiSeq;
		c.itemIndex = value;
		c.action = kind;
		return c;
	}

	public static Command reply( int offerId, boolean accepted ) {
		Command c = new Command();
		c.type = REPLY;
		c.cell = offerId;
		c.flag = accepted;
		return c;
	}

	public void writeTo( Bundle b ) {
		b.put( "type", type );
		b.put( "cell", cell );
		b.put( "item", itemIndex );
		b.put( "flag", flag );
		b.put( "action", action == null ? "" : action );
	}

	public static Command readFrom( Bundle b ) {
		Command c = new Command();
		c.type = b.getInt( "type" );
		c.cell = b.getInt( "cell" );
		c.itemIndex = b.getInt( "item" );
		c.flag = b.getBoolean( "flag" );
		c.action = b.getString( "action" );
		return c;
	}
}
