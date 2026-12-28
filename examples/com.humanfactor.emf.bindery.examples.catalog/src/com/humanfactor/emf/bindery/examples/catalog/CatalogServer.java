/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.examples.catalog;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Serves a {@link LibraryCatalog} to browsers, with the JDK's web server: a page, the JSON it shows, and an event each
 * time the library changes. It answers on this computer only and asks for no sign-in.
 */
public final class CatalogServer implements AutoCloseable {

	private static final String BOOKS = "/api/books/";

	private final LibraryCatalog catalog;
	private final HttpServer http;
	/** Virtual threads, because each open page keeps one waiting for events. */
	private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

	/** @param port the port to listen on, or 0 for any free one */
	public CatalogServer(LibraryCatalog catalog, int port) throws IOException {
		this.catalog = catalog;
		http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
		http.setExecutor(threads);
		http.createContext("/", this::home);
		http.createContext("/api/library", exchange -> json(exchange, catalog::overview));
		http.createContext(BOOKS, exchange -> json(exchange,
				() -> catalog.book(exchange.getRequestURI().getPath().substring(BOOKS.length()))));
		http.createContext("/api/status", exchange -> json(exchange, catalog::status));
		http.createContext("/api/events", this::events);
		http.start();
	}

	/** @return the address of the page */
	public String getAddress() {
		return "http://localhost:" + http.getAddress().getPort() + "/";
	}

	private void home(HttpExchange exchange) throws IOException {
		if (!"/".equals(exchange.getRequestURI().getPath())) {
			send(exchange, 404, "text/plain", "Not found");
			return;
		}
		try (InputStream page = CatalogServer.class.getResourceAsStream("index.html")) {
			exchange.getResponseHeaders().set("Content-Security-Policy",
					"default-src 'none'; connect-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'");
			send(exchange, 200, "text/html", new String(page.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	private static void json(HttpExchange exchange, Supplier<LibraryCatalog.Page> answer) throws IOException {
		LibraryCatalog.Page page;
		try {
			page = answer.get();
		} catch (IllegalStateException noModel) { // an update failed halfway, and the server can't be reached
			send(exchange, 503, "application/json", "{}");
			return;
		}
		if (page == null) {
			send(exchange, 404, "application/json", "{}");
			return;
		}
		exchange.getResponseHeaders().set("ETag", page.tag());
		exchange.getResponseHeaders().set("Cache-Control", "no-cache"); // keep it, but ask whether it changed
		if (page.tag().equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
			exchange.sendResponseHeaders(304, -1);
			exchange.close();
			return;
		}
		send(exchange, 200, "application/json", page.json());
	}

	private static void send(HttpExchange exchange, int status, String type, String text) throws IOException {
		try (exchange) {
			byte[] body = text.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
			exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
			exchange.sendResponseHeaders(status, body.length);
			exchange.getResponseBody().write(body);
		}
	}

	// docs:start events
	/** Tells a page of every change until it goes away, with server-sent events. */
	private void events(HttpExchange exchange) throws IOException {
		Semaphore changes = new Semaphore(0);
		Runnable listener = changes::release; // quick: the replica waits for its listener
		catalog.addListener(listener);
		try (exchange) {
			exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
			exchange.getResponseHeaders().set("Cache-Control", "no-store");
			exchange.sendResponseHeaders(200, 0);
			OutputStream out = exchange.getResponseBody();
			String next = "retry: 2000\n\n";
			while (true) {
				out.write(next.getBytes(StandardCharsets.UTF_8)); // fails once the page is gone
				out.flush();
				boolean changed = changes.tryAcquire(15, TimeUnit.SECONDS);
				changes.drainPermits(); // several changes need one event
				next = changed ? "event: changed\ndata:\n\n" : ": still here\n\n";
			}
		} catch (InterruptedException closing) {
			Thread.currentThread().interrupt();
		} finally {
			catalog.removeListener(listener);
		}
	}
	// docs:end events

	/** Stops answering. The catalog stays open. */
	@Override
	public void close() {
		threads.shutdownNow();
		http.stop(0);
	}
}
