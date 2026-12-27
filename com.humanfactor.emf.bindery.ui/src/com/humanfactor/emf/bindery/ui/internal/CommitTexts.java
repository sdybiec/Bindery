/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.internal;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;

import com.humanfactor.emf.bindery.core.EDocumentCommit;

/** A commit's texts, as the Document History view and a past version's editor show them (ON-06). */
public final class CommitTexts {

	private CommitTexts() {
	}

	/** @return when it was committed, in the user's time zone and format, or "Unknown time" if the server has none */
	public static String time(EDocumentCommit commit) {
		return Instant.EPOCH.equals(commit.time()) ? "Unknown time"
				: DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
						.format(commit.time());
	}
}
