/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.tests;

import static com.humanfactor.emf.bindery.engine.cdo.tests.CdoLockingTest.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.common.util.URI;
import org.eclipse.net4j.Net4jUtil;
import org.eclipse.net4j.channel.IChannel;
import org.eclipse.net4j.internal.tcp.TCPClientConnector;
import org.eclipse.net4j.internal.tcp.TCPConnector;
import org.eclipse.net4j.internal.tcp.TCPConnectorFactory;
import org.eclipse.net4j.signal.ISignalProtocol;
import org.eclipse.net4j.tcp.TCPUtil;
import org.eclipse.net4j.util.container.ContainerUtil;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.event.IListener;
import org.eclipse.net4j.util.lifecycle.LifecycleState;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.spi.net4j.InternalChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/** Connections over TCP, as applications have (02-engines.md, CDO engine, Connecting over TCP). */
class CdoTcpTest {

	/** Well under the 10 seconds that Net4j waits when it goes wrong. */
	private static final Duration SOON = Duration.ofSeconds(5);

	private CdoTestServer server;
	private CdoDocumentEngine engine;

	@BeforeEach
	void setUp() {
		server = new CdoTestServer(Map.of(), true, true, true, "repo");
		engine = engine();
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		server.close();
	}

	private static CdoDocumentEngine engine() {
		EDocumentEngines engines = new EDocumentEngines();
		return new CdoDocumentEngine(() -> engines, CdoDocumentEngine.TCP);
	}

	private static URI uri(int port) {
		return URI.createURI("cdo://localhost:" + port + "/repo/Orders.tracker");
	}

	@Test
	void edoc601_aServerThatRefusesFailsAtOnceAndCanBeTriedAgain() throws Exception {
		int port;
		try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			port = free.getLocalPort();
		}

		for (int i = 0; i < 2; i++) {
			EDocumentException refused = assertTimeout(SOON,
					() -> assertThrows(EDocumentException.class, () -> engine.open(uri(port), null, null)));
			assertEquals(EDocumentError.SERVER_UNREACHABLE, refused.getError());
		}

		server.listen(port);
		engine.create(uri(port), Tracker.newTracker("Orders"), null, null);
	}

	/** The server answers after the connector's state was looked at, and before anybody listens for a change. */
	@Test
	void on07_aServerThatAnswersAtTheWrongMomentIsntWaitedFor() {
		IManagedContainer container = ContainerUtil.createContainer();
		Net4jUtil.prepareContainer(container);
		TCPUtil.prepareContainer(container);
		container.registerFactory(new TCPConnectorFactory() {
			@Override
			protected TCPConnector createConnector() {
				return new TCPClientConnector() {
					@Override
					public void addListener(IListener listener) {
						while (getLifecycleState() == LifecycleState.ACTIVATING) {
							Thread.onSpinWait();
						}
						super.addListener(listener);
					}
				};
			}
		});
		LifecycleUtil.activate(container);
		try {
			int port = server.listen();
			assertTimeout(SOON, () -> CdoDocumentEngine.TCP.connect(container, "localhost:" + port));
		} finally {
			LifecycleUtil.deactivate(container);
		}
	}

	/** Checking a local copy out opens and closes sessions on one connection, which runs into this now and then. */
	@Test
	void on07_aClosedChannelDoesntHoldUpTheOthers() throws Exception {
		EDocument document = engine.create(uri(server.listen()), Tracker.newTracker("Orders"), null, null);
		CDONet4jSession session = (CDONet4jSession) CDOUtil.getCDOObject(document.getRoot()).cdoView().getSession();
		IChannel channel = ((ISignalProtocol<?>) session.options().getNet4jProtocol()).getChannel();
		TCPConnector connector = (TCPConnector) channel.getMultiplexer();
		InternalChannel closed = (InternalChannel) connector.openChannel();
		closed.close();
		connector.multiplexChannel(closed); // as if it had closed with something left to send

		document.getRoot().eSet(Tracker.NAME, "Changed");
		assertTimeout(SOON, () -> document.save(null, null));
	}

	@Test
	void off01_closingDoesntWaitForTheWatchesAnswer(@TempDir Path folder) throws Exception {
		try (CdoKeeperTest.Relay relay = new CdoKeeperTest.Relay(server.listen())) {
			engine.create(uri(relay.port()), Tracker.newTracker("Orders"), null, null);
			engine.dispose();
			Map<String, Object> offline = Map.of(CdoDocumentEngine.OPTION_OFFLINE, true);
			CdoDocumentEngine away = engine();
			away.setOfflineFolder(folder.toFile());
			away.open(uri(relay.port()), offline, null);
			away.dispose();
			await(() -> Thread.getAllStackTraces().keySet().stream().noneMatch(CdoTcpTest::isWatch));

			relay.swallowSecondAnswers();
			away = engine();
			away.setOfflineFolder(folder.toFile());
			away.open(uri(relay.port()), offline, null);
			await(CdoTcpTest::isTheWatchWaiting);
			assertTimeout(SOON, away::dispose);
		}
	}

	private static boolean isWatch(Thread thread) {
		return thread.getName().startsWith("Bindery CDO offline watch:");
	}

	private static boolean isTheWatchWaiting() {
		for (Map.Entry<Thread, StackTraceElement[]> each : Thread.getAllStackTraces().entrySet()) {
			if (isWatch(each.getKey())) {
				for (StackTraceElement frame : each.getValue()) {
					if (frame.getClassName().endsWith("SignalProtocol") && frame.getMethodName().equals("startSignal")) {
						return true;
					}
				}
			}
		}
		return false;
	}
}
