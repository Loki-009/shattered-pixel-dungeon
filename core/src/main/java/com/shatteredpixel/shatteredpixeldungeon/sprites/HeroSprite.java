/*
 * Pixel Dungeon
 * Copyright (C) 2012-2015 Oleg Dolya
 *
 * Shattered Pixel Dungeon
 * Copyright (C) 2014-2026 Evan Debenham
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>
 */

package com.shatteredpixel.shatteredpixeldungeon.sprites;

import com.shatteredpixel.shatteredpixeldungeon.Assets;
import com.shatteredpixel.shatteredpixeldungeon.Dungeon;
import com.shatteredpixel.shatteredpixeldungeon.actors.buffs.HeroDisguise;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.Hero;
import com.shatteredpixel.shatteredpixeldungeon.actors.hero.HeroClass;
import com.shatteredpixel.shatteredpixeldungeon.scenes.GameScene;
import com.watabou.gltextures.SmartTexture;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.Camera;
import com.watabou.noosa.Game;
import com.watabou.noosa.Image;
import com.watabou.noosa.TextureFilm;
import com.watabou.utils.Callback;
import com.watabou.utils.PointF;
import com.watabou.utils.RectF;
import com.shatteredpixel.shatteredpixeldungeon.multiplayer.Multiplayer;
import com.shatteredpixel.shatteredpixeldungeon.multiplayer.MpClocks;

public class HeroSprite extends CharSprite {
	
	private static final int FRAME_WIDTH	= 12;
	private static final int FRAME_HEIGHT	= 15;
	
	private static final int RUN_FRAMERATE	= 20;
	
	private static TextureFilm tiers;
	
	private Animation fly;
	private Animation read;

	//the hero this sprite draws (heroes of other players have sprites too)
	private Hero owner;

	public HeroSprite() {
		this( Dungeon.hero );
	}

	public HeroSprite( Hero hero ) {
		super();
		owner = hero;
		
		texture( owner.spritesheet() );
		updateArmor();
		
		link( owner );

		if (ch.isAlive())
			idle();
		else
			die();
	}

	public void disguise(HeroClass cls){
		texture( cls.spritesheet() );
		updateArmor();
	}
	
	public void updateArmor() {

		TextureFilm film = new TextureFilm( tiers(), owner().tier(), FRAME_WIDTH, FRAME_HEIGHT );
		
		idle = new Animation( 1, true );
		idle.frames( film, 0, 0, 0, 1, 0, 0, 1, 1 );
		
		run = new Animation( RUN_FRAMERATE, true );
		run.frames( film, 2, 3, 4, 5, 6, 7 );
		
		die = new Animation( 20, false );
		die.frames( film, 8, 9, 10, 11, 12, 11 );
		
		attack = new Animation( 15, false );
		attack.frames( film, 13, 14, 15, 0 );
		
		zap = attack.clone();
		
		operate = new Animation( 8, false );
		operate.frames( film, 16, 17, 16, 17 );
		
		fly = new Animation( 1, true );
		fly.frames( film, 18 );

		read = new Animation( 20, false );
		read.frames( film, 19, 20, 20, 20, 20, 20, 20, 20, 20, 19 );
		
		if (owner().isAlive())
			idle();
		else
			die();
	}

	private Hero owner() {
		return owner != null ? owner : Dungeon.hero;
	}

	private boolean followedByCamera() {
		return owner() == Dungeon.hero;
	}
	
	@Override
	public void place( int p ) {
		super.place( p );
		if (followedByCamera() && Game.scene() instanceof GameScene) Camera.main.panFollow(this, 5f);
	}

	@Override
	public void move( int from, int to ) {
		super.move( from, to );
		if (ch != null && ch.flying) {
			play( fly );
		}
		if (followedByCamera()) Camera.main.panFollow(this, 20f);
	}

	@Override
	public void idle() {
		super.idle();
		if (ch != null && ch.flying) {
			play( fly );
		}
	}

	@Override
	public void jump( int from, int to, float height, float duration,  Callback callback ) {
		super.jump( from, to, height, duration, callback );
		play( fly );
		if (followedByCamera()) Camera.main.panFollow(this, 20f);
	}

	public synchronized void read() {
		animCallback = new Callback() {
			@Override
			public void call() {
				idle();
				ch.onOperateComplete();
			}
		};
		play( read );
	}

	@Override
	public void bloodBurstA(PointF from, int damage) {
		//Does nothing.

		/*
		 * This is both for visual clarity, and also for content ratings regarding violence
		 * towards human characters. The heroes are the only human or human-like characters which
		 * participate in combat, so removing all blood associated with them is a simple way to
		 * reduce the violence rating of the game.
		 */
	}

	@Override
	public void update() {
		sleeping = ch.isAlive() && ((Hero)ch).resting;
		
		super.update();
		updateTurnRing();
	}

	//multiplayer: a ring under the hero whose turn is next while heroes share a clock (bright for your own hero)
	private Image turnRing;

	private void updateTurnRing() {
		boolean show = false, mine = false;
		if (Multiplayer.active && ch instanceof Hero && ch.isAlive() && parent != null && visible) {
			int me = Multiplayer.partyIndexOf( (Hero) ch );
			if (me >= 0 && MpClocks.turnOf( me ) == me) {
				show = true;
				mine = ((Hero) ch).isLocalHero();
			}
		}
		if (!show) {
			if (turnRing != null) turnRing.visible = false;
			return;
		}
		if (turnRing == null || turnRing.parent != parent) {
			if (turnRing != null) turnRing.killAndErase();
			turnRing = new Image( "icon:ring" );
			parent.addToBack( turnRing );
		}
		turnRing.visible = true;
		turnRing.x = x + (width - turnRing.width()) / 2f;
		turnRing.y = y + height - turnRing.height() * 0.8f;
		float pulse = 0.65f + 0.35f * (float) Math.sin( Game.timeTotal * 5f );
		turnRing.hardlight( mine ? 0xFFD860 : 0xC8C8D8 );
		turnRing.alpha( mine ? pulse : 0.55f );
	}

	@Override
	public void kill() {
		if (turnRing != null) turnRing.killAndErase();
		super.kill();
	}
	
	public void sprint( float speed ) {
		run.delay = 1f / speed / RUN_FRAMERATE;
	}
	
	public static TextureFilm tiers() {
		if (tiers == null) {
			SmartTexture texture = TextureCache.get( Assets.Sprites.ROGUE );
			tiers = new TextureFilm( texture, texture.width, FRAME_HEIGHT );
		}
		
		return tiers;
	}

	public static Image avatar( Hero hero ){
		if (hero.buff(HeroDisguise.class) != null){
			return avatar(hero.buff(HeroDisguise.class).getDisguise(), hero.tier());
		} else {
			return avatar(hero.spritesheet(), hero.tier());
		}
	}
	
	public static Image avatar( HeroClass cl, int armorTier ) {
		return avatar( cl.spritesheet(), armorTier );
	}

	/** A portrait from any hero sheet (a class's own, or one recoloured for a player's character). */
	public static Image avatar( String sheet, int armorTier ) {
		
		RectF patch = tiers().get( armorTier );
		Image avatar = new Image( sheet );
		RectF frame = avatar.texture.uvRect( 1, 0, FRAME_WIDTH, FRAME_HEIGHT );
		frame.shift( patch.left, patch.top );
		avatar.frame( frame );
		
		return avatar;
	}

	/** Head and shoulders only (for small icons), from any hero sheet. */
	public static Image bust( String sheet ) {
		RectF patch = tiers().get( 0 );
		Image img = new Image( sheet );
		RectF frame = img.texture.uvRect( 1, 0, FRAME_WIDTH, 11 );
		frame.shift( patch.left, patch.top );
		img.frame( frame );
		return img;
	}
}
