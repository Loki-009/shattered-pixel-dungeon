/*
 * Shattered Pixel Dungeon multiplayer fork
 * Copyright (C) 2026 contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.shatteredpixel.shatteredpixeldungeon.windows;

import com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer;
import com.shatteredpixel.shatteredpixeldungeon.scenes.PixelScene;
import com.shatteredpixel.shatteredpixeldungeon.ui.RedButton;
import com.shatteredpixel.shatteredpixeldungeon.ui.RenderedTextBlock;
import com.shatteredpixel.shatteredpixeldungeon.ui.ScrollPane;
import com.shatteredpixel.shatteredpixeldungeon.ui.Window;
import com.watabou.noosa.Game;
import com.watabou.noosa.ui.Component;

import java.util.ArrayList;

/** Party chat: every message (scroll up for older ones), and a button to write one. New messages also show up in the game log. */
public class WndChat extends Window {

	//(sized to the screen: never wider than it, and the message list gets shorter on short screens)
	private final int WIDTH = Math.max( 112, Math.min( 140, (int) PixelScene.uiCamera.width - 8 ) );
	private final int PANE_H = Math.max( 40, Math.min( 110, (int) PixelScene.uiCamera.height - 80 ) );
	private static final int BTN_H = 18;

	private final RenderedTextBlock title;
	private final RenderedTextBlock lines;
	private final ScrollPane pane;
	private final RedButton write;
	private final RedButton close;
	private int shownCount = -1;

	public WndChat() {
		super();

		title = PixelScene.renderTextBlock( "Party chat", 9 );
		title.hardlight( TITLE_COLOR );
		add( title );

		pane = new ScrollPane( new Component() );
		add( pane );
		lines = PixelScene.renderTextBlock( 6 );
		lines.maxWidth( WIDTH - 4 );
		pane.content().add( lines );

		write = new RedButton( "Write a message" ) {
			@Override
			protected void onClick() {
				Game.scene().addToFront( new WndTextInput( "Say to your party", null, "", 120, false, "Send", "Cancel" ) {
					@Override
					public void onSelect( boolean positive, String text ) {
						if (positive && text != null && !text.trim().isEmpty()) {
							Multiplayer.sendChat( text );
						}
					}
				} );
			}
		};
		add( write );

		close = new RedButton( "Close" ) {
			@Override
			protected void onClick() {
				hide();
			}
		};
		add( close );

		refresh();
	}

	private void refresh() {
		shownCount = Multiplayer.chatCount;
		Multiplayer.chatUnread = 0;

		ArrayList<String> all = Multiplayer.chatHistory();
		StringBuilder sb = new StringBuilder();
		for (String line : all) {
			if (sb.length() > 0) sb.append( '\n' );
			sb.append( line );
		}
		lines.text( sb.length() == 0 ? "No messages yet. Say hi to your party!" : sb.toString() );

		title.setPos( (WIDTH - title.width()) / 2f, 2 );
		float paneY = title.bottom() + 4;
		lines.setPos( 0, 0 );
		float textH = lines.height();
		float paneH = Math.min( PANE_H, Math.max( 12, textH ) );
		pane.content().setSize( WIDTH, textH );
		pane.setRect( 0, paneY, WIDTH, paneH );
		//the newest messages are at the bottom
		pane.scrollTo( 0, Math.max( 0, textH - paneH ) );
		float y = paneY + paneH + 6;
		write.setRect( 0, y, WIDTH, BTN_H );
		y += BTN_H + 2;
		close.setRect( 0, y, WIDTH, BTN_H );
		y += BTN_H;
		resize( WIDTH, (int) y );
	}

	@Override
	public void update() {
		super.update();
		if (Multiplayer.chatCount != shownCount) refresh();
	}
}
