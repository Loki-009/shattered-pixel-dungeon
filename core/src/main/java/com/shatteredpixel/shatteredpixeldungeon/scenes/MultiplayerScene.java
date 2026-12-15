/*
 * Shattered Pixel Dungeon multiplayer fork
 * Copyright (C) 2026 contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.shatteredpixel.shatteredpixeldungeon.scenes;

import com.shatteredpixel.shatteredpixeldungeon.SPDSettings;
import com.shatteredpixel.shatteredpixeldungeon.ShatteredPixelDungeon;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroClass;
import com.shatteredpixel.shatteredpixeldungeon.multiplayer.Session;
import com.shatteredpixel.shatteredpixeldungeon.ui.ExitButton;
import com.shatteredpixel.shatteredpixeldungeon.ui.RedButton;
import com.shatteredpixel.shatteredpixeldungeon.ui.RenderedTextBlock;
import com.shatteredpixel.shatteredpixeldungeon.ui.ScrollPane;
import com.shatteredpixel.shatteredpixeldungeon.ui.TitleBackground;
import com.shatteredpixel.shatteredpixeldungeon.windows.WndTextInput;
import com.watabou.noosa.Camera;
import com.watabou.noosa.ui.Component;

import java.util.ArrayList;

/** Create or join a room, wait for friends, start the game. */
public class MultiplayerScene extends PixelScene {

	private RenderedTextBlock title;
	private RenderedTextBlock info;
	private RenderedTextBlock playerList;
	//one line per player in the room; the host gets a "Kick" button beside each guest
	private final ArrayList<RenderedTextBlock> playerRows = new ArrayList<>();
	private final ArrayList<RedButton> kickButtons = new ArrayList<>();
	private com.shatteredpixel.shatteredpixeldungeon.ui.ChatButton chatButton;
	private static final float ROW_H = 13;
	private RedButton btnHost, btnLanHost, btnLanJoin, btnJoin, btnName, btnRelay, btnClass, btnStart, btnLeave, btnMode, btnDeath, btnWait, btnLook;

	//everything but the title background, the close button and the chat button lives in a scrolling pane, so the
	//lobby is usable on any screen size (a short landscape phone scrolls instead of overlapping)
	private ScrollPane list;
	private Component content;

	private int shownVersion = -1;
	private boolean inRoom = false;
	private int myClass = 0;

	@Override
	public void create() {
		super.create();

		uiCamera.visible = false;
		int w = Camera.main.width;
		int h = Camera.main.height;

		add( new TitleBackground( w, h ) );

		content = new Component();
		list = new ScrollPane( content );
		add( list );

		title = renderTextBlock( "Multiplayer", 12 );
		content.add( title );

		info = renderTextBlock( "", 7 );
		content.add( info );

		playerList = renderTextBlock( "", 7 );
		content.add( playerList );

		btnHost = new RedButton( "Create room" ) {
			@Override
			protected void onClick() {
				Session s = new Session( true, SPDSettings.mpRelay(), Session.randomCode(), SPDSettings.mpName() );
				s.setMyClass( myClass );
				s.open();
				inRoom = true;
				shownVersion = -1;
				layoutAll();
			}
		};
		content.add( btnHost );

		btnLanHost = new RedButton( "Create local room (same Wi-Fi/hotspot)", 6 ) {
			@Override
			protected void onClick() {
				Session s = Session.lanHost( SPDSettings.mpName() );
				s.setMyClass( myClass );
				s.open();
				inRoom = true;
				shownVersion = -1;
				layoutAll();
			}
		};
		content.add( btnLanHost );

		btnLanJoin = new RedButton( "Join local room (same Wi-Fi/hotspot)", 6 ) {
			@Override
			protected void onClick() {
				ShatteredPixelDungeon.scene().addToFront( new WndTextInput( "Join local room", "Address shown on the host's screen", SPDSettings.mpLanIp(), 40, false, "Join", "Cancel" ) {
					@Override
					public void onSelect( boolean positive, String text ) {
						if (positive && text.trim().length() > 0) {
							SPDSettings.mpLanIp( text.trim() );
							Session s = Session.lanGuest( text.trim(), SPDSettings.mpName() );
							s.setMyClass( myClass );
							s.open();
							inRoom = true;
							shownVersion = -1;
							layoutAll();
						}
					}
				} );
			}
		};
		content.add( btnLanJoin );

		btnJoin = new RedButton( "Join room" ) {
			@Override
			protected void onClick() {
				ShatteredPixelDungeon.scene().addToFront( new WndTextInput( "Join room", "Enter the 4 letter room code", "", 8, false, "Join", "Cancel" ) {
					@Override
					public void onSelect( boolean positive, String text ) {
						if (positive && text.trim().length() > 0) {
							Session s = new Session( false, SPDSettings.mpRelay(), text.trim(), SPDSettings.mpName() );
							s.setMyClass( myClass );
							s.open();
							inRoom = true;
							shownVersion = -1;
							layoutAll();
						}
					}
				} );
			}
		};
		content.add( btnJoin );

		btnName = new RedButton( "Name: " + SPDSettings.mpName(), 6 ) {
			@Override
			protected void onClick() {
				ShatteredPixelDungeon.scene().addToFront( new WndTextInput( "Your name", "", SPDSettings.mpName(), 16, false, "OK", "Cancel" ) {
					@Override
					public void onSelect( boolean positive, String text ) {
						if (positive && text.trim().length() > 0) {
							SPDSettings.mpName( text.trim() );
							btnName.text( "Name: " + SPDSettings.mpName() );
						}
					}
				} );
			}
		};
		content.add( btnName );

		btnRelay = new RedButton( "Server: " + SPDSettings.mpRelay(), 6 ) {
			@Override
			protected void onClick() {
				ShatteredPixelDungeon.scene().addToFront( new WndTextInput( "Relay server", "Address of the relay, starting with wss://", SPDSettings.mpRelay(), 200, false, "OK", "Cancel" ) {
					@Override
					public void onSelect( boolean positive, String text ) {
						if (positive && text.trim().length() > 0) {
							SPDSettings.mpRelay( text.trim() );
							btnRelay.text( "Server: " + SPDSettings.mpRelay() );
						}
					}
				} );
			}
		};
		content.add( btnRelay );

		//the player's own character (sent to the room when joining)
		btnLook = new RedButton( "Character", 7 ) {
			@Override
			protected void onClick() {
				ShatteredPixelDungeon.scene().addToFront( new com.shatteredpixel.shatteredpixeldungeon.windows.WndCharacter() );
			}
		};
		content.add( btnLook );

		btnClass = new RedButton( "Class", 7 ) {
			@Override
			protected void onClick() {
				HeroClass[] all = HeroClass.values();
				//only the classes this player has unlocked
				do {
					myClass = (myClass + 1) % all.length;
				} while (!all[myClass].isUnlocked());
				Session s = Session.current;
				if (s != null) s.setMyClass( myClass );
				updateClassLabel();
			}
		};
		content.add( btnClass );
		if (!HeroClass.values()[myClass].isUnlocked()) myClass = 0;
		updateClassLabel();

		btnMode = new RedButton( "Mode", 6 ) {
			@Override
			protected void onClick() {
				Session s = Session.current;
				if (s != null && s.host) s.cycleGameMode();
			}
		};
		content.add( btnMode );

		btnDeath = new RedButton( "Death", 6 ) {
			@Override
			protected void onClick() {
				Session s = Session.current;
				if (s != null && s.host) s.cycleDeathMode();
			}
		};
		content.add( btnDeath );

		btnWait = new RedButton( "Fight wait", 6 ) {
			@Override
			protected void onClick() {
				Session s = Session.current;
				if (s != null && s.host) s.cycleFightWait();
			}
		};
		content.add( btnWait );

		btnStart = new RedButton( "Start game" ) {
			@Override
			protected void onClick() {
				Session s = Session.current;
				if (s != null && s.host) s.requestStart();
			}
		};
		content.add( btnStart );

		btnLeave = new RedButton( "Leave room" ) {
			@Override
			protected void onClick() {
				Session s = Session.current;
				if (s != null) s.close();
				inRoom = false;
				shownVersion = -1;
				layoutAll();
			}
		};
		content.add( btnLeave );

		ExitButton exit = new ExitButton() {
			@Override
			protected void onClick() {
				Session s = Session.current;
				if (s != null && !s.started) s.close();
				ShatteredPixelDungeon.switchNoFade( TitleScene.class );
			}
		};
		exit.setPos( w - exit.width(), 0 );
		add( exit );

		//party chat, while waiting in the room
		chatButton = new com.shatteredpixel.shatteredpixeldungeon.ui.ChatButton();
		chatButton.place( w - 2, exit.bottom() + 2 );
		add( chatButton );

		Session existing = Session.current;
		inRoom = existing != null && !existing.closed;
		layoutAll();
		fadeIn();
	}

	private String lobbyInfo( Session s ) {
		String text = s.status;
		if (s.host) {
			if (s.lan) {
				text += s.lanAddresses.isEmpty() ? "\nNo Wi-Fi/hotspot address found." : "\nOthers join with: " + s.lanAddresses.get( 0 );
				if (s.lanAddresses.size() > 1) text += " (or " + s.lanAddresses.get( 1 ) + ")";
			} else {
				text += "\nRoom code: " + s.code;
			}
		}
		return text;
	}

	private void updateClassLabel() {
		HeroClass[] all = HeroClass.values();
		btnClass.text( "Class: " + all[myClass].title() + " (tap to change)" );
	}

	private void layoutAll() {
		int w = Camera.main.width;
		int h = Camera.main.height;
		float y = 6;
		float bw = Math.min( 140, w - 20 );
		float x = (w - bw) / 2f;

		title.setPos( (w - title.width()) / 2f, y );
		y += title.height() + 6;

		info.maxWidth( (int) bw );
		info.setPos( x, y );
		float infoY = y;

		boolean hostSession = Session.current != null && Session.current.host;

		btnHost.visible = btnHost.active = !inRoom;
		btnJoin.visible = btnJoin.active = !inRoom;
		btnLanHost.visible = btnLanHost.active = !inRoom;
		btnLanJoin.visible = btnLanJoin.active = !inRoom;
		btnName.visible = btnName.active = !inRoom;
		btnRelay.visible = btnRelay.active = !inRoom;
		btnClass.visible = btnClass.active = true;
		btnLook.visible = btnLook.active = !inRoom;
		btnStart.visible = btnStart.active = inRoom && hostSession;
		btnMode.visible = btnMode.active = inRoom && hostSession;
		btnDeath.visible = btnDeath.active = inRoom && hostSession;
		btnWait.visible = btnWait.active = inRoom && hostSession;
		btnLeave.visible = btnLeave.active = inRoom;
		playerList.visible = playerList.active = inRoom;
		if (chatButton != null) chatButton.visible = chatButton.active = inRoom;
		for (RenderedTextBlock r : playerRows) r.visible = inRoom;
		for (RedButton b : kickButtons) if (b != null) b.visible = b.active = inRoom;

		if (!inRoom) {
			info.text( "Play with friends over the internet. One player creates a room, the others join with its code. Pick your class below." );
			info.maxWidth( (int) bw );
			y = infoY + info.height() + 6;
			btnHost.setRect( x, y, bw, 18 );  y += 20;
			btnJoin.setRect( x, y, bw, 18 );  y += 20;
			btnLanHost.setRect( x, y, bw, 14 );  y += 16;
			btnLanJoin.setRect( x, y, bw, 14 );  y += 16;
			btnClass.setRect( x, y, bw / 2f - 1, 16 );
			btnLook.setRect( x + bw / 2f + 1, y, bw / 2f - 1, 16 ); y += 18;
			btnName.setRect( x, y, bw, 14 );  y += 16;
			btnRelay.setRect( x, y, bw, 14 );  y += 14;
		} else {
			//the room: status, the players, the settings, then the buttons, top to bottom
			y = infoY + info.height() + 4;
			for (int i = 0; i < playerRows.size(); i++) {
				RenderedTextBlock row = playerRows.get( i );
				RedButton kb = kickButtons.get( i );
				row.maxWidth( (int) (bw - 30) );
				row.setPos( x, y + (ROW_H - row.height()) / 2f );
				align( row );
				if (kb != null) kb.setRect( x + bw - 26, y, 26, ROW_H - 1 );
				y += ROW_H;
			}
			y += 4;
			playerList.maxWidth( (int) bw );
			playerList.setPos( x, y );
			y += playerList.height() + 6;
			btnClass.setRect( x, y, bw, 16 );  y += 18;
			if (hostSession) {
				btnMode.setRect( x, y, bw, 14 );  y += 16;
				btnDeath.setRect( x, y, bw, 14 );  y += 16;
				btnWait.setRect( x, y, bw, 14 );  y += 16;
				btnStart.setRect( x, y, bw, 18 );  y += 20;
			}
			btnLeave.setRect( x, y, bw, 16 );  y += 16;
		}

		//scroll when it is taller than the screen
		float keepScroll = content.camera() != null ? content.camera().scroll.y : 0;
		content.setSize( w, Math.max( h, y + 10 ) );
		list.setRect( 0, 0, w, h );
		list.scrollTo( 0, keepScroll );
	}

	@Override
	public void update() {
		super.update();
		Session s = Session.current;
		if (inRoom && (s == null || s.closed)) {
			String msg = s == null ? "Disconnected." : s.status;
			inRoom = false;
			layoutAll();
			info.text( msg );
			shownVersion = -1;
			return;
		}
		if (inRoom && s != null && s.version != shownVersion) {
			shownVersion = s.version;
			info.text( lobbyInfo( s ) );
			btnMode.text( "Mode: " + com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer.MODE_NAMES[s.gameMode] );
			btnDeath.text( "Death: " + com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer.DEATH_NAMES[s.deathMode] );
			btnWait.text( "Wait for idle teammates: " + com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer.FIGHT_WAIT_NAMES[s.fightWait] );
			StringBuilder sb = new StringBuilder();
			rebuildPlayerRows( s );
			if (!s.host) {
				//(the host sees these on its buttons)
				sb.append( "Mode: " ).append( com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer.MODE_NAMES[s.gameMode] );
				sb.append( "\nDeath: " ).append( com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer.DEATH_NAMES[s.deathMode] );
				sb.append( "\nIn a fight, an idle teammate's turn passes after: " ).append( com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer.FIGHT_WAIT_NAMES[s.fightWait] );
			}
			String rules = com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer.partyRulesText( s.playersSnapshot().size() );
			if (!rules.isEmpty()) sb.append( sb.length() > 0 ? "\n" : "" ).append( rules );
			playerList.text( sb.toString() );
			layoutAll();
			info.text( lobbyInfo( s ) );
		}
	}

	private void rebuildPlayerRows( final Session s ) {
		for (RenderedTextBlock r : playerRows) r.killAndErase();
		for (RedButton b : kickButtons) if (b != null) b.killAndErase();
		playerRows.clear();
		kickButtons.clear();
		ArrayList<Session.Player> ps = s.playersSnapshot();
		HeroClass[] all = HeroClass.values();
		for (final Session.Player p : ps) {
			String line = p.name + (p.id == s.myId ? " (you)" : "") + " - "
					+ all[Math.max( 0, Math.min( p.cls, all.length - 1 ) )].title();
			RenderedTextBlock row = renderTextBlock( line, 7 );
			row.visible = inRoom;
			content.add( row );
			playerRows.add( row );
			RedButton kb = null;
			if (s.canKick() && p.id != s.myId) {
				final int pid = p.id;
				final String pname = p.name;
				kb = new RedButton( "Kick", 6 ) {
					@Override
					protected void onClick() {
						confirmKick( pid, pname );
					}
				};
				kb.visible = inRoom;
				content.add( kb );
			}
			kickButtons.add( kb );
		}
	}

	private void confirmKick( final int pid, final String name ) {
		ShatteredPixelDungeon.scene().addToFront( new com.shatteredpixel.shatteredpixeldungeon.windows.WndOptions(
				"Kick " + name + "?", name + " leaves the room and cannot join it again.", "Kick", "Cancel" ) {
			@Override
			protected void onSelect( int index ) {
				Session cur = Session.current;
				if (index == 0 && cur != null && cur.canKick()) cur.kick( pid );
			}
		} );
	}

	@Override
	protected void onBackPressed() {
		Session s = Session.current;
		if (s != null && !s.started) s.close();
		ShatteredPixelDungeon.switchNoFade( TitleScene.class );
	}
}
