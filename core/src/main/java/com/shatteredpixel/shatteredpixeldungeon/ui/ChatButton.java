/*
 * Shattered Pixel Dungeon multiplayer fork
 * Copyright (C) 2026 contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.shatteredpixel.shatteredpixeldungeon.ui;

import com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer;
import com.shatteredpixel.shatteredpixeldungeon.scenes.GameScene;
import com.shatteredpixel.shatteredpixeldungeon.windows.WndChat;

/** Party chat, under the journal and menu buttons. Shows how many messages are unread. */
public class ChatButton extends RedButton {

	private float right;
	private int shownUnread = -1;

	public ChatButton() {
		super( "Chat", 6 );
	}

	/** Places it with its right edge at this x (it grows to the left when it shows a count). */
	public void place( float rightEdge, float top ) {
		right = rightEdge;
		setRect( right - 30, top, 30, 13 );
		shownUnread = -1;
	}

	@Override
	protected void onClick() {
		if (com.shatteredpixel.shatteredpixeldungeon.ShatteredPixelDungeon.scene() instanceof GameScene) {
			GameScene.show( new WndChat() );
		} else {
			//(in the lobby)
			com.shatteredpixel.shatteredpixeldungeon.ShatteredPixelDungeon.scene().addToFront( new WndChat() );
		}
	}

	@Override
	public void update() {
		super.update();
		int unread = Multiplayer.chatUnread;
		if (unread == shownUnread) return;
		shownUnread = unread;
		text( unread > 0 ? "Chat (" + unread + ")" : "Chat" );
		textColor( unread > 0 ? 0xFFFF44 : 0xFFFFFF );
		float w = unread > 0 ? 42 : 30;
		setRect( right - w, top(), w, 13 );
	}
}
