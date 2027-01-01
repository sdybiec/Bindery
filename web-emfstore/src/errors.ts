// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The EDOC exceptions for what the browser client of EMFStore reports (05-browser.md, EMFStore engine, Errors).
import {
  displayName,
  EDocumentError,
  type EDocumentErrorInfo,
  EDocumentException,
} from "@humanfactor/bindery-web";
import { CopyInUseError, ModelChangedError, ServerError, UnknownModelError } from "emfstore-web-client";

/** EDOC-206: the changes were made with an older model than the project has now. */
export function notCarried(uri: string, to: string, cause?: unknown): EDocumentException {
  const detail = "changes can't be moved to a new version in the browser";
  return new EDocumentException(EDocumentError.CHANGES_NOT_CARRIED, { uri: displayName(uri), to, detail }, { cause });
}

export function failure(
  e: unknown,
  uri: string,
  server: string,
  permission: "read" | "write",
  otherwise: EDocumentErrorInfo = EDocumentError.SAVE_FAILED,
): EDocumentException {
  if (e instanceof EDocumentException) {
    return e;
  }
  const name = displayName(uri);
  const detail = String((e as { message?: unknown })?.message ?? e).replace(/\.$/, "");
  const as = (error: EDocumentErrorInfo, values: Record<string, unknown>) =>
    new EDocumentException(error, { uri: name, server, ...values }, { cause: e });
  if (e instanceof UnknownModelError) {
    return as(EDocumentError.UNKNOWN_CONTENT_TYPE, { nsUri: e.packages.join(", ") });
  }
  if (e instanceof CopyInUseError) {
    return as(EDocumentError.OPEN_IN_ANOTHER_WINDOW, {});
  }
  if (e instanceof ModelChangedError) {
    return e.cause instanceof UnknownModelError // the app no longer has the older model
      ? failure(e.cause, uri, server, permission)
      : notCarried(uri, "unknown", e);
  }
  if (e instanceof ServerError) {
    switch (e.status) {
      case 0:
      case 502:
      case 504:
        return as(EDocumentError.SERVER_UNREACHABLE, {});
      case 401:
        return as(EDocumentError.SIGN_IN_NEEDED, {});
      case 403:
        return as(EDocumentError.ACCESS_DENIED, { permission });
      case 404:
        return as(EDocumentError.NOT_FOUND, {});
      case 409:
        return as(EDocumentError.OUT_OF_DATE, {});
      case 410:
        return as(EDocumentError.DIFFERENT_HISTORY, {});
      case 423:
        return as(EDocumentError.BUSY, {});
      case 503:
        return as(EDocumentError.IN_MAINTENANCE, { detail });
    }
  }
  return as(otherwise, { detail });
}
