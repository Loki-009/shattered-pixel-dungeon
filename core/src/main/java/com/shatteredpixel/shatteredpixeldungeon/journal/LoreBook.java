/*
 * Shattered Pixel Dungeon multiplayer fork
 * Copyright (C) 2026 contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.shatteredpixel.shatteredpixeldungeon.journal;

import com.shatteredpixel.shatteredpixeldungeon.SPDSettings;
import com.shatteredpixel.shatteredpixeldungeon.Statistics;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroClass;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroSubClass;
import com.shatteredpixel.shatteredpixeldungeon.items.artifacts.CloakOfShadows;
import com.shatteredpixel.shatteredpixeldungeon.items.artifacts.HolyTome;
import com.shatteredpixel.shatteredpixeldungeon.items.weapon.SpiritBow;
import com.shatteredpixel.shatteredpixeldungeon.items.weapon.melee.MagesStaff;
import com.shatteredpixel.shatteredpixeldungeon.utils.GLog;

/**
 * Each class has a lore book about its first hero: the story of one full run, with the tactics that carried it.
 * A page opens when the player (as that class) reaches its milestone. Kept on the device, per class, so in
 * multiplayer every player earns their own pages.
 */
public class LoreBook {

	public static final int PAGES = 10;     //nine of story, then the portrait
	public static final int PORTRAIT = 9;

	//milestone kinds
	private static final int FREE = 0, DEPTH = 1, GEAR = 2, SUBCLASS = 3, AMULET = 4;

	//what page n needs (kind, value)
	private static final int[][] NEEDS = {
			{ FREE, 0 }, { DEPTH, 3 }, { DEPTH, 6 }, { GEAR, 0 }, { DEPTH, 11 },
			{ SUBCLASS, 0 }, { DEPTH, 16 }, { DEPTH, 21 }, { DEPTH, 26 }, { AMULET, 0 },
	};

	private static String key( HeroClass cls ) {
		return "lore_" + cls.name();
	}

	public static int mask( HeroClass cls ) {
		return SPDSettings.getInt( key( cls ), 1 ) | 1;
	}

	public static boolean unlocked( HeroClass cls, int page ) {
		return (mask( cls ) & (1 << page)) != 0;
	}

	public static int unlockedCount( HeroClass cls ) {
		return Integer.bitCount( mask( cls ) & ((1 << PAGES) - 1) );
	}

	/** what the player has to do to open this page */
	public static String hint( HeroClass cls, int page ) {
		int kind = NEEDS[page][0], v = NEEDS[page][1];
		switch (kind) {
			case DEPTH:
				return v == 3 ? "Reach depth 3." : "Go beyond depth " + (v - 1) + ".";
			case SUBCLASS:
				return "Choose a subclass.";
			case AMULET:
				return "Take the Amulet of Yendor.";
			case GEAR:
				switch (cls) {
					case WARRIOR: return "Wear armour upgraded to +3.";
					case MAGE: return "Raise your staff to +3.";
					case ROGUE: return "Raise your cloak to +2.";
					case HUNTRESS: return "Raise your spirit bow to +3.";
					case DUELIST: return "Wield a weapon upgraded to +3.";
					default: return "Raise your Holy Tome to +2.";
				}
			default:
				return "";
		}
	}

	private static boolean met( Hero h, int page ) {
		int kind = NEEDS[page][0], v = NEEDS[page][1];
		switch (kind) {
			case FREE:
				return true;
			case DEPTH:
				return Statistics.deepestFloor >= v;
			case SUBCLASS:
				return h.subClass != HeroSubClass.NONE;
			case AMULET:
				return Statistics.amuletObtained;
			case GEAR:
				switch (h.heroClass) {
					case WARRIOR:
						return h.belongings.armor != null && h.belongings.armor.level() >= 3;
					case MAGE: {
						MagesStaff s = h.belongings.getItem( MagesStaff.class );
						return s != null && s.level() >= 3;
					}
					case ROGUE: {
						CloakOfShadows c = h.belongings.getItem( CloakOfShadows.class );
						return c != null && c.level() >= 2;
					}
					case HUNTRESS: {
						SpiritBow b = h.belongings.getItem( SpiritBow.class );
						return b != null && b.level() >= 3;
					}
					case DUELIST:
						return h.belongings.weapon != null && h.belongings.weapon.level() >= 3;
					case CLERIC: {
						HolyTome t = h.belongings.getItem( HolyTome.class );
						return t != null && t.level() >= 2;
					}
				}
				return false;
			default:
				return false;
		}
	}

	/** Opens any page whose milestone this hero has reached (called now and then for the hero this phone plays). */
	public static void check( Hero h ) {
		if (h == null || h.heroClass == null || h.belongings == null) return;
		int mask = mask( h.heroClass );
		int now = mask;
		for (int p = 1; p < PAGES; p++) {
			if ((now & (1 << p)) == 0 && met( h, p )) now |= 1 << p;
		}
		if (now == mask) return;
		SPDSettings.put( key( h.heroClass ), now );
		int fresh = now & ~mask;
		for (int p = 1; p < PAGES; p++) {
			if ((fresh & (1 << p)) != 0) {
				GLog.p( p == PORTRAIT ? "The last page of your lore book has opened: the old hero's portrait."
						: "A new page of your lore book has opened: " + title( h.heroClass, p ) + "." );
			}
		}
	}

	public static String title( HeroClass cls, int page ) {
		return TEXT[cls.ordinal()][page][0];
	}

	public static String body( HeroClass cls, int page ) {
		return TEXT[cls.ordinal()][page][1];
	}

	/** the first hero of each class, as the book names them */
	public static String heroName( HeroClass cls ) {
		switch (cls) {
			case WARRIOR: return "Brann the Unbroken";
			case MAGE: return "Orsolya the Quiet";
			case ROGUE: return "Vesper of the Knife";
			case HUNTRESS: return "Aelwyn Greenhand";
			case DUELIST: return "Corvin Vale";
			default: return "Ilios, Keeper of the Tome";
		}
	}

	/** the name of the book itself */
	public static String bookName( HeroClass cls ) {
		switch (cls) {
			case WARRIOR: return "The Quartermaster's Ledger";
			case MAGE: return "The Margin Notes";
			case ROGUE: return "A Confession, Whispered";
			case HUNTRESS: return "The Trail Journal";
			case DUELIST: return "Letters of Challenge";
			default: return "The Prayer Book";
		}
	}

	//in HeroClass order: warrior, mage, rogue, huntress, duelist, cleric. Each class has 10 entries (the last is the portrait).
	private static final String[][][] TEXT = {
			{ // WARRIOR
					{ "Entry 1: The Oath",
							"Brann the Unbroken signed for a worn sword, a cloth coat and a seal of cracked iron, and told the quartermaster the Amulet was a long walk downstairs. First line in the margin: never fight in the open. Stand in a doorway or a corridor so enemies reach you one at a time, and eat only when the hunger bar says so." },
					{ "Entry 2: The Sewers",
							"Floors one to four: rats, crabs and gnolls. Brann read unknown scrolls standing still with the room empty, and drank unknown potions at full health, away from grass in case one was fire. He saved his early upgrade scrolls instead of spending them on the first sword, and kept three darts for anything that ran." },
					{ "Entry 3: The Goo",
							"The Goo waits in a flooded room and heals while it stands in water. Brann dragged it onto dry floor and fought from a doorway. When it swelled up for its heavy blow he stepped back one tile, so the blow struck nothing, then hit it again. The seal's shield soaked what little got through." },
					{ "Entry 4: Armour",
							"Page of upgrades: all of it into the armour. Brann never split a scroll between two items. A plus-three coat turned the Prison's skeletons and thieves into paperwork. Kill a thief before it runs, or hit it once and chase it. Heroic Leap crosses a gap, or closes on an archer before it shoots twice." },
					{ "Entry 5: Tengu",
							"Tengu throws bombs and vanishes. Brann crossed the arena without ever walking in a straight line, waited at corners for the masked man to blink close, and when the fire traps woke he stopped chasing and made Tengu come to him. Keep a healing potion for this floor. The next ones are worse." },
					{ "Entry 6: The Vow",
							"Below the Prison the caves hold bats, brutes and spinners. Here Brann took his vow. The Berserker grows stronger the closer to death, the Gladiator chains blows into a combo. Shockwave and Endure are for the worst room, not the first. Never let a brute pin you in the open." },
					{ "Entry 7: DM-300",
							"The machine at the bottom of the caves feeds its shield from pylons. Brann broke the pylons while it was busy on the far side, then fought it where it had to come around a corner. He rested between rounds. A warrior's patience outlasts the metal." },
					{ "Entry 8: The City",
							"The Dwarven City: monks, warlocks, golems. Brann killed warlocks by stepping out of their line of sight and rounding the corner to catch them in melee. The Dwarf King raises the dead, so Brann struck the king while the skeletons were busy and never stood where the bones could surround him." },
					{ "Entry 9: The Halls",
							"In the Halls, evil eyes burn a line across the floor: break line of sight before they charge. Scorpios sting from range, so close on them fast. Yog-Dzewa cannot be hurt until its fists fall. Brann cut them down one by one, stepped out of the beam, and finished the old god with a notched sword." },
					{ "The Old Warrior", "" },
			},
			{ // MAGE
					{ "Note 1: The Oath",
							"Orsolya the Quiet carried a staff with a wand of magic missile fused into it, and a head full of theory. First note: a mage who is hit has already lost. Zap from range, retreat through a door, and let the staff recharge while the rats are still wondering where she went." },
					{ "Note 2: The Sewers",
							"Keep the missiles for what hits hardest: crabs and gnoll bruisers. Rats can be bashed with the staff or darted. Orsolya wrote down every wand she found and read unknown scrolls only when alone. Search the dead ends. The dungeon hides more than it shows." },
					{ "Note 3: The Goo",
							"The Goo heals in water, so she lured it onto dry stone. Missile from the far end of the room, a step back when it swelled for its heavy swing, then another missile. She counted charges aloud. A mage with an empty staff is a scholar holding a stick." },
					{ "Note 4: The Staff",
							"Every upgrade scroll went into the staff and nothing else. At plus three it recharged fast enough to fight each encounter with a zap in hand. She imbued it with the best wand she found, and from then on every blow carried that wand's magic: lightning, fire, or something worse." },
					{ "Note 5: Tengu",
							"Tengu hunts by blinking from place to place. Orsolya fought from a spot with two exits, zapped him as he arrived and walked away when he threw. Bombs explode where they land, so never stand on the old marks. Elemental Blast is for the moment he has nowhere to run." },
					{ "Note 6: The School",
							"In the caves she chose a school. The Battlemage fights with the staff itself, every strike carrying the imbued wand's power. The Warlock marks foes and feeds on their souls, healing as they die. Both agree on one thing: never let a brute reach you." },
					{ "Note 7: DM-300",
							"The machine mends itself through its pylons. Orsolya cast from behind cover, broke the pylons while it was busy elsewhere, and kept moving. Wild Magic fired the wands she was not using. Warp Beacon, set before the fight, got her out twice." },
					{ "Note 8: The City",
							"Dwarf warlocks curse from afar and monks fight with bare fists. She fought around corners where only one could see her. Against the King she kept her distance and burned the skeletons as they rose. The king is only dangerous with help." },
					{ "Note 9: The Halls",
							"She carried every wand she owned. An evil eye cannot see her if a wall stands between, and succubi charm, so kill them at range. Yog-Dzewa's fists fell to zaps from across the chamber, out of reach of the eye. She finished the old god with the staff's last charges." },
					{ "The Old Mage", "" },
			},
			{ // ROGUE
					{ "Whisper 1: The Job",
							"I took the Amulet job for the same reason I take any job. They gave me a dagger, a handful of darts and a cloak that I swore was warm. It is not warm. It makes me hard to see, which is better. Rule one: a dagger does far more damage to anything that has not noticed you. Be unnoticed." },
					{ "Whisper 2: The Sewers",
							"Rats do not hear a quiet step. I walked, did not run, stabbed the sleepers and drew the awake ones to a corner. Searching costs a turn but pays: a trap is cheaper to find than to trigger. When the cloak is charged I cross a room with it. When it is not, I fight at the door." },
					{ "Whisper 3: The Goo",
							"The Goo hates being ignored. I went unseen, circled behind and stabbed it while it chewed on the water. Pumped up it hits like a boulder, so I did not stay beside it for that turn. It heals in water, so I made sure it never stood in any." },
					{ "Whisper 4: The Cloak",
							"Upgrade the cloak, I told myself, and the cloak will carry you. A better cloak holds its shadow longer and recharges faster. I put my upgrade scrolls into it and kept my daggers sharp. A thief robbing a thief is poetry: in the Prison I took back what the skeletons' friends had stolen." },
					{ "Whisper 5: Tengu",
							"Tengu is a thief of another kind: he steals distance. I let him throw, read where each bomb would land and walked around the blast. With the cloak up he could not target me. I struck from behind when he reappeared, and was gone before he could answer." },
					{ "Whisper 6: The Choice",
							"In the caves I chose. The Assassin: sneak attacks that kill outright and a Death Mark that finishes what I begin. The Freerunner: speed, momentum and a body that does not get hit. Whichever you take, Smoke Bomb is your exit and Shadow Clone is your second pair of hands." },
					{ "Whisper 7: DM-300",
							"DM-300 never sleeps, so I had nothing to stab. I broke the pylons while it chased my clone, struck its back when the clone held its eye, and stayed out of its charge lane. A machine cannot follow what it cannot see." },
					{ "Whisper 8: The City",
							"The dwarves have warlocks and monks who notice everything. I stayed out of sight lines, slid past the golems and killed warlocks first, from behind a corner. The King wakes the dead. I let them wander after a decoy and struck him where his guards were not." },
					{ "Whisper 9: The Halls",
							"Evil eyes shoot a line, so I never stood in line. Succubi charm, so I killed them from the dark. Yog-Dzewa: its fists fall to patient knife work, keep out of the eye, and finish it before the cloak runs out. Then I took the Amulet. It is not warm either." },
					{ "The Old Rogue", "" },
			},
			{ // HUNTRESS
					{ "Day 1: Leaving the Wood",
							"Aelwyn left the forest with a spirit bow that never runs out of arrows and a cloak of green leather. First entry: distance is armour. Shoot from where they cannot reach you, back away as they close, and never melee what you can kite. The bow returns to the quiver. The forest taught her to waste nothing." },
					{ "Day 3: The Sewers",
							"She shot rats across the room and learned the sewers like a trail: long rooms are for shooting, doorways are for waiting. Tall grass blocks sight, so she let enemies walk into it blind. Search before resting, and rest only where the dungeon is quiet." },
					{ "Day 6: The Goo",
							"The Goo cannot reach what it cannot touch. Aelwyn shot it from the far end of its room while it fought the water, backed away when it swelled for its heavy swing and shot again. She never let it close. Dry ground, long lines, patience." },
					{ "Day 9: The Bow",
							"Every upgrade into the bow, she decided: a bow that kills faster is a bow that is hit less. At plus three the arrows found their mark more often and bit deeper. In the Prison she shot first, retreated through doors, and put Spectral Blades on the stragglers." },
					{ "Day 12: Tengu",
							"Tengu blinked between the pillars and she stayed between the walls. She shot when he arrived, moved when he threw, and used Spectral Blades when the clones appeared. Nature's Power, saved for this fight, made every arrow count." },
					{ "Day 15: Two Trails",
							"In the caves she followed one of two trails. The Sniper marks a target, and every shot after strikes harder and from further away. The Warden speaks to the plants and wears the forest as armour. Both want long sightlines and punish enemies who must cross open ground." },
					{ "Day 18: DM-300",
							"DM-300 charges in straight lines, so she did not stand in them. Arrows from a distance, pylons broken while the machine was busy, a step out of the charge and a shot at its back. The caves are cramped. She chose the widest cavern for the fight." },
					{ "Day 21: The City",
							"Warlocks shoot, so she shot first, ducking behind a pillar between volleys. Monks wanted her close and she did not oblige. The King summons skeletons: she shot those and held the long hall, so the king had to cross the whole room to reach her." },
					{ "Day 24: The Halls",
							"An evil eye's beam cannot turn a corner. Scorpios must be closed on or avoided. Yog-Dzewa's fists fell to arrows from across the chamber while the eye's beam found only stone. At the end the arrows were all that was left of the forest, and they were enough." },
					{ "The Old Huntress", "" },
			},
			{ // DUELIST
					{ "Letter 1: The Challenge",
							"To whom it may concern: I, Corvin Vale, challenge the dungeon to single combat. I bring a rapier, a few throwing weapons and one rule: one opponent at a time. Where there are two, I find a corridor. Every weapon has a trick of its own. Learn the trick before you carry the weapon." },
					{ "Letter 2: The Sewers",
							"I treat the rats as practice. The rapier's lunge strikes from two tiles away, so close the gap with a lunge and finish before they answer. Gnolls and crabs hit harder, so I fight them where only one may stand beside me." },
					{ "Letter 3: The Goo",
							"I disliked how the Goo made me wait. Lunge, strike, step back from the swollen blow, lunge again. A duel is rhythm and the Goo has a very obvious one. Mind the water: it mends there." },
					{ "Letter 4: The Blade",
							"A duellist needs the right blade, not the biggest. Every upgrade went into one weapon, and I learned its special move before I trusted it. A special move costs a charge, so use it when it ends the fight. At plus three the Prison's skeletons were rehearsals." },
					{ "Letter 5: Tengu",
							"Tengu is a duellist in a mask. I matched his pace: step forward when he blinks in, lunge once, step off the line when a bomb falls. Feint, when I had it, made his strikes land on empty air. He has the arena. I had the discipline." },
					{ "Letter 6: The School",
							"Two schools, one choice. The Champion fights with two weapons at once. The Monk puts the blade down and fights with bare hands, quick and merciless. Choose the one that matches how you already fight, not the one that sounds grander." },
					{ "Letter 7: DM-300",
							"A machine does not respect a duel, so I made it observe one. Out of its charge lanes, striking when it turned, away from the pylons until I had broken them. Patience wins against a machine. Haste loses a limb." },
					{ "Letter 8: The City",
							"The city gave me my first real rivals: monks who do not flinch, warlocks who strike at range. I took them one at a time at corners. The Dwarf King made the dead his seconds, and I dismissed them first." },
					{ "Letter 9: The Halls",
							"Evil eyes: break their line. Scorpios: close in and finish them. Succubi: do not let them charm you, kill them in two strikes. Yog-Dzewa is a duel I would have refused if it were fair. I fought its fists, then its eye, then the thing behind them." },
					{ "The Old Duelist", "" },
			},
			{ // CLERIC
					{ "First Verse: The Descent",
							"Ilios, Keeper of the Tome, went down with a book that holds light and a prayer for the lost. You are not a warrior and you need not be. Hold the line with armour, heal when you must, spend the tome's spells on the right enemy at the right moment, and let the charges return before the next fight." },
					{ "Second Verse: The Sewers",
							"She learned each spell by casting it on a rat, and learned its cost and its effect. The rats forgave her. A cleric who knows what a prayer does does not waste one. Fight in doorways, and rest after every fight until the tome is full." },
					{ "Third Verse: The Goo",
							"The Goo hates the light as all swamp things do. She drew it onto dry ground, spent the tome's strongest spell as it swelled for its heavy blow, and stepped aside. She healed between rounds. A cleric who rests wins." },
					{ "Fourth Verse: The Tome",
							"Upgrades into the Holy Tome: more charges, faster recharge, stronger prayers. She wore the best armour she found and trusted the tome to do what the sword could not. By the Prison, enemies fell to a single prayer and a single swing." },
					{ "Fifth Verse: Tengu",
							"Tengu's shadows split the fight in four. She stayed beside a wall and let them come to her one at a time. When his bombs flew she moved, when they landed she returned. The light does not argue with a wall." },
					{ "Sixth Verse: The Vow",
							"In the caves she chose between two vows. The Priest heals, protects and calls on the saints. The Paladin fights with a holy edge and shields those beside her. Priest for the party that cannot be everywhere, Paladin for the one that must hold the door." },
					{ "Seventh Verse: DM-300",
							"DM-300 cannot be prayed to, only outlasted. She stood where the machine had to turn a corner, healed between charges and let the pylons fail before she struck. Keep the tome charged. A spent cleric is only a person in robes." },
					{ "Eighth Verse: The City",
							"In the city warlocks curse and monks strike. She killed warlocks first, shielded herself against monks and treated the Dwarf King's skeletons as the congregation she had to quiet before the sermon." },
					{ "Ninth Verse: The Halls",
							"The Halls are where the tome earned its keep. Succubi cannot charm what dies at range, evil eyes cannot burn behind a wall, and Yog-Dzewa's fists fall to patience. When the god opened its eye, she closed hers and read the last page aloud." },
					{ "The Old Cleric", "" },
			},
	};
}
