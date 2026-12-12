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

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** A small WebSocket client (RFC 6455), text messages only. No outside libraries needed. */
public class NetSocket {

	public interface Listener {
		void onOpen();
		void onMessage( String text );
		//reason is a short human-readable text, e.g. "HTTP 404" or "connection lost"
		void onClose( String reason );
	}

	private final String url;
	private final Listener listener;

	private Socket socket;
	private InputStream in;
	private OutputStream out;

	private volatile boolean open = false;
	private volatile boolean closing = false;
	private boolean closeReported = false;

	private final Object writeLock = new Object();
	private final SecureRandom rng = new SecureRandom();

	public NetSocket( String url, Listener listener ) {
		this.url = url;
		this.listener = listener;
	}

	public void connect() {
		Thread t = new Thread( new Runnable() {
			@Override
			public void run() {
				runSocket();
			}
		}, "mp-socket" );
		t.setDaemon( true );
		t.start();
	}

	public boolean isOpen() {
		return open;
	}

	public void send( String text ) {
		if (!open) return;
		try {
			writeFrame( 1, text.getBytes( StandardCharsets.UTF_8 ) );
		} catch (IOException e) {
			shutdown( "connection lost" );
		}
	}

	public void close() {
		closing = true;
		try {
			if (open) writeFrame( 8, new byte[0] );
		} catch (IOException e) {
			//already gone
		}
		shutdown( "closed" );
	}

	private void runSocket() {
		String reason = "connection lost";
		try {
			URI uri = new URI( url );
			boolean tls = "wss".equalsIgnoreCase( uri.getScheme() );
			String host = uri.getHost();
			int port = uri.getPort() != -1 ? uri.getPort() : (tls ? 443 : 80);
			String path = uri.getRawPath();
			if (path == null || path.isEmpty()) path = "/";
			if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();

			//a server name can have several addresses (Cloudflare has IPv4 and IPv6 ones),
			//and some networks only let some of them through, so try each in turn
			java.net.InetAddress[] addresses = java.net.InetAddress.getAllByName( host );
			Socket raw = null;
			IOException lastError = null;
			for (java.net.InetAddress address : addresses) {
				Socket attempt = new Socket();
				try {
					attempt.connect( new InetSocketAddress( address, port ), 6000 );
					raw = attempt;
					break;
				} catch (IOException e) {
					lastError = e;
					try {
						attempt.close();
					} catch (IOException ignored) {
					}
				}
			}
			if (raw == null) throw lastError != null ? lastError : new IOException( "no address for " + host );
			raw.setTcpNoDelay( true );
			if (tls) {
				SSLSocket s = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket( raw, host, port, true );
				s.startHandshake();
				socket = s;
			} else {
				socket = raw;
			}
			in = new BufferedInputStream( socket.getInputStream() );
			out = socket.getOutputStream();

			byte[] keyBytes = new byte[16];
			rng.nextBytes( keyBytes );
			String key = new String( Base64Coder.encode( keyBytes ) );
			String req = "GET " + path + " HTTP/1.1\r\n"
					+ "Host: " + host + "\r\n"
					+ "Upgrade: websocket\r\n"
					+ "Connection: Upgrade\r\n"
					+ "Sec-WebSocket-Key: " + key + "\r\n"
					+ "Sec-WebSocket-Version: 13\r\n\r\n";
			out.write( req.getBytes( StandardCharsets.UTF_8 ) );
			out.flush();

			String status = readLine();
			if (status == null || !status.contains( " 101" )) {
				String code = "?";
				if (status != null) {
					String[] parts = status.split( " " );
					if (parts.length > 1) code = parts[1];
				}
				shutdown( "HTTP " + code );
				return;
			}
			String line;
			while ((line = readLine()) != null && !line.isEmpty()) {
				//skip the response headers
			}

			open = true;
			startPinger();
			listener.onOpen();
			readLoop();
		} catch (Exception e) {
			reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
		}
		shutdown( closing ? "closed" : reason );
	}

	private void startPinger() {
		Thread t = new Thread( new Runnable() {
			@Override
			public void run() {
				while (open) {
					try {
						Thread.sleep( 20000 );
						if (open) writeFrame( 9, new byte[0] );
					} catch (Exception e) {
						return;
					}
				}
			}
		}, "mp-ping" );
		t.setDaemon( true );
		t.start();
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
		return sb.length() == 0 ? null : sb.toString();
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
		while (!closing) {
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
			} else if (op == 10) {
				//pong, nothing to do
			} else if (op == 1 || op == 2 || op == 0) {
				if (op != 0) {
					fragmentOp = op;
					fragments = new ByteArrayOutputStream();
				}
				if (fragments == null) continue;
				fragments.write( payload );
				if (fin) {
					byte[] whole = fragments.toByteArray();
					fragments = null;
					if (fragmentOp == 1) {
						listener.onMessage( new String( whole, StandardCharsets.UTF_8 ) );
					}
				}
			}
		}
	}

	private void writeFrame( int op, byte[] payload ) throws IOException {
		synchronized (writeLock) {
			if (out == null) throw new IOException( "not connected" );
			int len = payload.length;
			out.write( 0x80 | op );
			if (len < 126) {
				out.write( 0x80 | len );
			} else if (len < 65536) {
				out.write( 0x80 | 126 );
				out.write( len >> 8 );
				out.write( len & 0xFF );
			} else {
				out.write( 0x80 | 127 );
				for (int i = 7; i >= 0; i--) out.write( (int) (((long) len >> (8 * i)) & 0xFF) );
			}
			byte[] mask = new byte[4];
			rng.nextBytes( mask );
			out.write( mask );
			byte[] masked = new byte[len];
			for (int i = 0; i < len; i++) masked[i] = (byte) (payload[i] ^ mask[i & 3]);
			out.write( masked );
			out.flush();
		}
	}

	private void shutdown( String reason ) {
		open = false;
		try {
			if (socket != null) socket.close();
		} catch (IOException e) {
			//ignore
		}
		boolean report;
		synchronized (this) {
			report = !closeReported;
			closeReported = true;
		}
		if (report) listener.onClose( reason );
	}
}
