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

import com.badlogic.gdx.utils.Base64Coder;
import com.watabou.utils.Bundle;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;

/**
 * The same job as the Cloudflare relay, but running inside the host's own phone, for people who are on the
 * same Wi-Fi or the host's hotspot. Nothing goes over the internet, so delay is tiny.
 * Speaks the same messages as the relay (see relay/src/index.js), one room only.
 */
public class LanRelay {

	public static final int PORT = 8765;
	private static final int MAX_PLAYERS = 4;
	private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

	private static LanRelay instance;

	public static synchronized LanRelay start() throws IOException {
		if (instance != null) instance.stop();
		instance = new LanRelay();
		return instance;
	}

	public static synchronized void shutdown() {
		if (instance != null) instance.stop();
		instance = null;
	}

	/** Addresses other devices can type in to reach this phone, most likely first. */
	public static ArrayList<String> localAddresses() {
		ArrayList<String> list = new ArrayList<>();
		try {
			Enumeration<NetworkInterface> nets = NetworkInterface.getNetworkInterfaces();
			for (NetworkInterface ni : Collections.list( nets )) {
				if (!ni.isUp() || ni.isLoopback()) continue;
				for (InetAddress a : Collections.list( ni.getInetAddresses() )) {
					if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
						String s = a.getHostAddress();
						//wifi / hotspot first, mobile data last
						String n = ni.getName().toLowerCase();
						if (n.startsWith( "wlan" ) || n.startsWith( "ap" ) || n.startsWith( "swlan" )) list.add( 0, s );
						else list.add( s );
					}
				}
			}
		} catch (Exception ignored) {
		}
		return list;
	}

	private final ServerSocket server;
	private final Client[] clients = new Client[MAX_PLAYERS];
	//name of whoever had each seat, so they can come back to it once the game started
	private final String[] known = new String[MAX_PLAYERS];
	//names the host removed from the room: they cannot come back
	private final java.util.HashSet<String> banned = new java.util.HashSet<>();
	private volatile boolean stopped = false;
	private String roomCode = null;
	private boolean started = false;

	private LanRelay() throws IOException {
		server = new ServerSocket( PORT );
		server.setReuseAddress( true );
		Thread t = new Thread( new Runnable() {
			@Override
			public void run() {
				acceptLoop();
			}
		}, "mp-lan-accept" );
		t.setDaemon( true );
		t.start();
	}

	private void stop() {
		stopped = true;
		try {
			server.close();
		} catch (IOException ignored) {
		}
		Client[] all;
		synchronized (this) {
			all = clients.clone();
		}
		for (Client c : all) if (c != null) c.closeQuietly();
	}

	private void acceptLoop() {
		while (!stopped) {
			try {
				final Socket s = server.accept();
				s.setTcpNoDelay( true );
				Thread t = new Thread( new Runnable() {
					@Override
					public void run() {
						new Client( s ).run();
					}
				}, "mp-lan-client" );
				t.setDaemon( true );
				t.start();
			} catch (IOException e) {
				if (stopped) return;
			}
		}
	}

	private static String cleanName( String raw ) {
		if (raw == null) return "player";
		StringBuilder sb = new StringBuilder();
		for (char c : raw.toCharArray()) {
			if (Character.isLetterOrDigit( c ) || c == ' ' || c == '_' || c == '-') sb.append( c );
		}
		String s = sb.toString().trim();
		if (s.length() > 16) s = s.substring( 0, 16 );
		return s.isEmpty() ? "player" : s;
	}

	private synchronized String playersJson() {
		StringBuilder sb = new StringBuilder( "[" );
		boolean first = true;
		for (Client c : clients) {
			if (c == null) continue;
			if (!first) sb.append( ',' );
			first = false;
			sb.append( "{\"id\":" ).append( c.id ).append( ",\"name\":\"" ).append( c.name ).append( "\"}" );
		}
		return sb.append( ']' ).toString();
	}

	/** The host removes a player: they are told, disconnected, and cannot come back under that name. */
	private void kick( int id ) {
		if (id <= 0 || id >= MAX_PLAYERS) return;
		Client target;
		synchronized (this) {
			target = clients[id];
			String name = target != null ? target.name : known[id];
			if (name != null) banned.add( name );
			//in the lobby the seat is free again (during a game it stays with the hero that left)
			if (!started) known[id] = null;
		}
		if (target != null) {
			target.send( "{\"t\":\"kicked\"}" );
			target.leave();
			target.closeQuietly();
		}
	}

	private synchronized void sendTo( int id, String text ) {
		if (id >= 0 && id < MAX_PLAYERS && clients[id] != null) clients[id].send( text );
	}

	private synchronized void broadcastGuests( String text, int except ) {
		for (int i = 1; i < MAX_PLAYERS; i++) {
			if (clients[i] != null && i != except) clients[i].send( text );
		}
	}

	private class Client {
		final Socket socket;
		InputStream in;
		OutputStream out;
		int id = -1;
		String name = "player";
		final Object writeLock = new Object();

		Client( Socket socket ) {
			this.socket = socket;
		}

		void closeQuietly() {
			try {
				socket.close();
			} catch (IOException ignored) {
			}
		}

		void send( String text ) {
			try {
				writeFrame( 1, text.getBytes( StandardCharsets.UTF_8 ) );
			} catch (IOException e) {
				closeQuietly();
			}
		}

		void run() {
			try {
				in = new BufferedInputStream( socket.getInputStream() );
				out = socket.getOutputStream();
				if (!handshake()) {
					closeQuietly();
					return;
				}
				readLoop();
			} catch (Exception ignored) {
			}
			leave();
			closeQuietly();
		}

		private String readLine() throws IOException {
			StringBuilder sb = new StringBuilder();
			int c;
			while ((c = in.read()) != -1) {
				if (c == '\n') {
					int n = sb.length();
					if (n > 0 && sb.charAt( n - 1 ) == '\r') sb.setLength( n - 1 );
					return sb.toString();
				}
				sb.append( (char) c );
				if (sb.length() > 8192) throw new IOException( "header too long" );
			}
			return null;
		}

		private void refuse( int code, String text ) throws IOException {
			String body = text;
			String resp = "HTTP/1.1 " + code + " " + text + "\r\nContent-Length: " + body.length()
					+ "\r\nConnection: close\r\n\r\n" + body;
			out.write( resp.getBytes( StandardCharsets.UTF_8 ) );
			out.flush();
		}

		private boolean handshake() throws IOException {
			String request = readLine();
			if (request == null) return false;
			String key = null;
			String line;
			while ((line = readLine()) != null && !line.isEmpty()) {
				int i = line.indexOf( ':' );
				if (i > 0 && line.substring( 0, i ).trim().equalsIgnoreCase( "Sec-WebSocket-Key" )) {
					key = line.substring( i + 1 ).trim();
				}
			}
			String[] parts = request.split( " " );
			if (parts.length < 2 || key == null) {
				refuse( 426, "expected a websocket" );
				return false;
			}
			String target = parts[1];
			String path = target;
			String query = "";
			int q = target.indexOf( '?' );
			if (q >= 0) {
				path = target.substring( 0, q );
				query = target.substring( q + 1 );
			}
			if (!path.startsWith( "/room/" )) {
				refuse( 404, "no such room" );
				return false;
			}
			String code = path.substring( 6 ).toUpperCase();
			boolean host = false;
			for (String kv : query.split( "&" )) {
				int e = kv.indexOf( '=' );
				if (e < 0) continue;
				String k = kv.substring( 0, e );
				String v = java.net.URLDecoder.decode( kv.substring( e + 1 ), "UTF-8" );
				if (k.equals( "role" )) host = v.equals( "host" );
				else if (k.equals( "name" )) name = cleanName( v );
			}

			boolean rejoined = false, late = false, wasStarted;
			Client replaced = null;
			synchronized (LanRelay.this) {
				wasStarted = started;
				if (host) {
					if (clients[0] != null) {
						refuse( 409, "room code already in use" );
						return false;
					}
					id = 0;
					roomCode = code;
					started = false;
					wasStarted = false;
					java.util.Arrays.fill( known, null );
					banned.clear();
					known[0] = name;
				} else {
					if (clients[0] == null) {
						refuse( 404, "no such room" );
						return false;
					}
					if (banned.contains( name )) {
						refuse( 403, "the host removed you from this room" );
						return false;
					}
					if (started) {
						//the same name comes back to its seat (even if its old connection has not timed out yet)
						for (int i = 1; i < MAX_PLAYERS; i++) {
							if (name.equals( known[i] )) {
								id = i;
								rejoined = true;
								replaced = clients[i];
								break;
							}
						}
						//otherwise a free seat, if there is one
						if (id < 0) {
							for (int i = 1; i < MAX_PLAYERS; i++) {
								if (known[i] == null && clients[i] == null) {
									id = i;
									late = true;
									known[i] = name;
									break;
								}
							}
						}
					} else {
						for (int i = 1; i < MAX_PLAYERS; i++) {
							if (clients[i] == null) {
								id = i;
								known[i] = name;
								break;
							}
						}
					}
					if (id < 0) {
						refuse( 403, "room is full" );
						return false;
					}
				}
				clients[id] = this;
			}
			//(its leave() sees it no longer holds the seat, so nobody is told it left)
			if (replaced != null) replaced.closeQuietly();

			try {
				MessageDigest sha = MessageDigest.getInstance( "SHA-1" );
				byte[] digest = sha.digest( (key + GUID).getBytes( StandardCharsets.UTF_8 ) );
				String accept = new String( Base64Coder.encode( digest ) );
				String resp = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
						+ "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
				out.write( resp.getBytes( StandardCharsets.UTF_8 ) );
				out.flush();
			} catch (Exception e) {
				return false;
			}

			String players = playersJson();
			send( "{\"t\":\"welcome\",\"id\":" + id + ",\"name\":\"" + name + "\",\"started\":" + wasStarted
					+ ",\"host\":0,\"rejoin\":" + rejoined + ",\"late\":" + late + ",\"players\":" + players + "}" );
			if (!host) {
				String joined = "{\"t\":\"joined\",\"id\":" + id + ",\"name\":\"" + name + "\",\"rejoin\":" + rejoined
						+ ",\"late\":" + late + ",\"players\":" + players + "}";
				sendTo( 0, joined );
				broadcastGuests( joined, id );
			}
			return true;
		}

		private void leave() {
			if (id < 0) return;
			synchronized (LanRelay.this) {
				if (clients[id] != this) return;
				clients[id] = null;
			}
			if (id == 0) {
				Client[] all;
				synchronized (LanRelay.this) {
					all = clients.clone();
					roomCode = null;
				}
				for (Client c : all) {
					if (c != null) {
						c.send( "{\"t\":\"closed\",\"reason\":\"host left\"}" );
						c.closeQuietly();
					}
				}
			} else {
				String left = "{\"t\":\"left\",\"id\":" + id + ",\"name\":\"" + name + "\"}";
				sendTo( 0, left );
				broadcastGuests( left, id );
			}
		}

		private void handleMessage( String text ) {
			Bundle b;
			try {
				b = Bundle.read( new ByteArrayInputStream( text.getBytes( StandardCharsets.UTF_8 ) ) );
			} catch (Exception e) {
				return;
			}
			String t = b.getString( "t" );
			if (t == null || t.isEmpty()) return;
			b.put( "from", id );
			String out = b.toString();
			if (id == 0 && t.equals( "kick" )) {
				kick( b.getInt( "id" ) );
				return;
			}
			if (id == 0) {
				if (t.equals( "start" )) {
					synchronized (LanRelay.this) {
						started = true;
					}
				}
				if (b.contains( "to" )) sendTo( b.getInt( "to" ), out );
				else broadcastGuests( out, -1 );
			} else {
				sendTo( 0, out );
			}
		}

		private byte[] readFully( int len ) throws IOException {
			byte[] data = new byte[len];
			int got = 0;
			while (got < len) {
				int n = in.read( data, got, len - got );
				if (n < 0) throw new IOException( "connection closed" );
				got += n;
			}
			return data;
		}

		private int readByte() throws IOException {
			int b = in.read();
			if (b < 0) throw new IOException( "connection closed" );
			return b;
		}

		private void readLoop() throws IOException {
			ByteArrayOutputStream fragments = null;
			int fragmentOp = 0;
			while (!stopped) {
				int b0 = readByte();
				int b1 = readByte();
				boolean fin = (b0 & 0x80) != 0;
				int op = b0 & 0x0F;
				boolean masked = (b1 & 0x80) != 0;
				long len = b1 & 0x7F;
				if (len == 126) {
					len = (readByte() << 8) | readByte();
				} else if (len == 127) {
					len = 0;
					for (int i = 0; i < 8; i++) len = (len << 8) | readByte();
				}
				if (len > 8 * 1024 * 1024) throw new IOException( "message too large" );
				byte[] mask = masked ? readFully( 4 ) : null;
				byte[] payload = readFully( (int) len );
				if (masked) {
					for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
				}
				if (op == 8) {
					return;
				} else if (op == 9) {
					writeFrame( 10, payload );
				} else if (op == 1 || op == 0) {
					if (op != 0) {
						fragmentOp = op;
						fragments = new ByteArrayOutputStream();
					}
					if (fragments == null) continue;
					fragments.write( payload );
					if (fin) {
						byte[] whole = fragments.toByteArray();
						fragments = null;
						if (fragmentOp == 1) handleMessage( new String( whole, StandardCharsets.UTF_8 ) );
					}
				}
			}
		}

		//server frames are not masked
		private void writeFrame( int op, byte[] payload ) throws IOException {
			synchronized (writeLock) {
				int len = payload.length;
				out.write( 0x80 | op );
				if (len < 126) {
					out.write( len );
				} else if (len < 65536) {
					out.write( 126 );
					out.write( len >> 8 );
					out.write( len & 0xFF );
				} else {
					out.write( 127 );
					for (int i = 7; i >= 0; i--) out.write( (int) (((long) len >> (8 * i)) & 0xFF) );
				}
				out.write( payload );
				out.flush();
			}
		}
	}
}
