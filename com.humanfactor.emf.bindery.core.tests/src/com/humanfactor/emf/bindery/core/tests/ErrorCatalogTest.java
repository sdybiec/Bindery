/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentMessages;

/** SPI-07: the generated catalog matches docs/spec/errors.json and follows the Message voice rules. */
class ErrorCatalogTest {

	private static JsonArray specErrors;

	@BeforeAll
	static void readSpec() throws IOException {
		String specDir = System.getProperty("bindery.spec.dir", "../docs/spec");
		Path json = Path.of(specDir, "errors.json");
		specErrors = JsonParser.parseString(Files.readString(json, StandardCharsets.UTF_8)).getAsJsonObject()
				.getAsJsonArray("errors");
	}

	@Test
	void spi07_enumHasEveryCatalogCodeInOrder() {
		List<String> specCodes = new ArrayList<>();
		specErrors.forEach(e -> specCodes.add(e.getAsJsonObject().get("code").getAsString()));
		List<String> enumCodes = Stream.of(EDocumentError.values()).map(EDocumentError::getCode).toList();
		assertEquals(specCodes, enumCodes);
	}

	@Test
	void spi07_enumMatchesErrorsJson() {
		for (JsonElement element : specErrors) {
			JsonObject spec = element.getAsJsonObject();
			String code = spec.get("code").getAsString();
			EDocumentError error = EDocumentError.forCode(code);
			assertNotNull(error, code);
			assertEquals(spec.get("constant").getAsString(), error.name(), code);
			assertEquals(spec.get("name").getAsString(), error.getCatalogName(), code);
			assertEquals(spec.get("severity").getAsString().toUpperCase(Locale.ROOT), error.getSeverity().name(), code);
			List<String> engines = new ArrayList<>();
			spec.getAsJsonArray("engines").forEach(e -> engines.add(e.getAsString()));
			assertEquals(engines, error.getEngineIds(), code);
			assertEquals(spec.get("message").getAsString(), EDocumentMessages.messageTemplate(error), code);
			assertEquals(spec.get("recovery").getAsString(), EDocumentMessages.recoveryTemplate(error), code);
			assertEquals(spec.get("retryable").getAsBoolean(), error.isRetryable(), code);
		}
	}

	@Test
	void spi07_tryingAgainCanHelpWhenTheServerOrOtherUsersStoodInTheWay() {
		assertEquals(List.of("EDOC-601", "EDOC-603", "EDOC-703", "EDOC-707"), Stream.of(EDocumentError.values())
				.filter(EDocumentError::isRetryable).map(EDocumentError::getCode).toList());
	}

	@Test
	void spi07_codesAreUnique() {
		assertEquals(EDocumentError.values().length,
				Stream.of(EDocumentError.values()).map(EDocumentError::getCode).distinct().count());
	}

	@ParameterizedTest
	@EnumSource(EDocumentError.class)
	void messageVoice_keepsItShort(EDocumentError error) {
		String message = EDocumentMessages.messageTemplate(error);
		assertTrue(message.split("\\s+").length <= 25, error.getCode() + " has more than 25 words");
		assertTrue(message.split("(?<=[.?])\\s+").length <= 2, error.getCode() + " has more than two sentences");
	}

	@ParameterizedTest
	@EnumSource(EDocumentError.class)
	void messageVoice_staysNeutral(EDocumentError error) {
		String message = EDocumentMessages.messageTemplate(error);
		assertFalse(message.contains("!"), error.getCode() + " has an exclamation mark");
		assertFalse(message.toLowerCase(Locale.ROOT).contains("oops"), error.getCode() + " says Oops");
		assertFalse(message.matches(".*\\w+Exception.*"), error.getCode() + " names an exception");
	}

	@ParameterizedTest
	@EnumSource(EDocumentError.class)
	void messageVoice_onlyWarningsAsk(EDocumentError error) {
		if (error.getSeverity() != EDocumentError.Severity.WARNING) {
			assertFalse(EDocumentMessages.messageTemplate(error).endsWith("?"), error.getCode());
		}
	}
}
