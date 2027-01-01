// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// What the tests against a real EMFStore server share. EmfStoreBrowserTest, in
// com.humanfactor.emf.bindery.engine.emfstore.tests, starts the server, fills projects from the desktop and runs them.
import { readFileSync } from "node:fs";
import { create, type EClass, type EList, type EObject, type EPackage, globalRegistry, ResourceSet } from "@emf-sapwood/core";
import { AddCommand, SetCommand } from "@emf-sapwood/edit";
import { loadXmi } from "@emf-sapwood/xmi";
import type { EDocument, EDocumentDiagnostic } from "@humanfactor/bindery-web";
import { EmfStoreClient } from "emfstore-web-client";
import { registerLibrary } from "../../web/test/fixtures.ts";
import { type EmfStoreDocument, EmfStoreDocumentEngine } from "../src/index.ts";

interface Setup {
  /** The interface for web clients. */
  readonly url: string;
  /** The server as addresses name it. */
  readonly server: string;
  readonly user: string;
  readonly password: string;
  /** The Ecore file of the desktop tests' ContractModel. */
  readonly model: string;
  /** Projects that each hold sales/Orders, with Order 1 and Order 2, and shared/Products, with Product 1. */
  readonly projects: string[];
  /** A project with one document, named Old, and no folders. */
  readonly old: string;
}

export const setup = JSON.parse(readFileSync(process.env["BINDERY_EMFSTORE_SETUP"] ??
  fail("Run these tests through EmfStoreBrowserTest, which starts an EMFStore server"), "utf8")) as Setup;

function fail(message: string): never {
  throw new Error(message);
}

let model: EPackage | null = null;

export async function registerModel(): Promise<EPackage> {
  if (model === null) {
    await registerLibrary(); // and Bindery's types
    const resource = new ResourceSet().createResource("file:/tracker.ecore");
    loadXmi(resource, readFileSync(setup.model));
    model = resource.contents.get(0) as EPackage;
    for (const each of model.eAllContents()) {
      const feature = each.eClass().getEStructuralFeature("eType");
      const type = feature === null ? null : each.eGet(feature) as EObject | null;
      if (type?.eIsProxy()) {
        each.eSet(feature!, globalRegistry.getEObject(String(type.eProxyURI())) ?? fail(`No ${type.eProxyURI()}`));
      }
    }
    globalRegistry.register(model);
  }
  return model;
}

/** An engine as another user's page has it. */
export async function newPage(): Promise<EmfStoreDocumentEngine> {
  await registerModel();
  const client = new EmfStoreClient({ url: setup.url });
  await client.logIn(setup.user, setup.password);
  return new EmfStoreDocumentEngine({ client: () => client });
}

let used = 0;

/** The address of a project no other test uses. */
export function newProject(): string {
  return `emfstore://${setup.server}/${setup.projects[used++] ?? fail("EmfStoreBrowserTest has to make more projects")}`;
}

export async function open(engine: EmfStoreDocumentEngine, uri: string, options = {}): Promise<EmfStoreDocument> {
  return (await engine.open(uri, options)) as EmfStoreDocument;
}

export function issue(title: string): EObject {
  const created = create(model!.getEClassifier("Issue") as EClass);
  created.eSet("title", title);
  return created;
}

export function tracker(...titles: string[]): EObject {
  const created = create(model!.getEClassifier("Tracker") as EClass);
  (created.eGet("issues") as EList<EObject>).addAll(titles.map(issue));
  return created;
}

export function issues(document: EDocument): EObject[] {
  return (document.root.eGet("issues") as EList<EObject>).toArray();
}

export function titles(document: EDocument): unknown[] {
  return issues(document).map((each) => each.eGet("title"));
}

export function add(document: EDocument, owner: EObject, feature: string, value: EObject): void {
  const domain = document.editingDomain;
  domain.execute(new AddCommand(domain, owner, owner.eClass().getEStructuralFeature(feature)!, [value]));
}

export function set(document: EDocument, object: EObject, feature: string, value: unknown): void {
  const domain = document.editingDomain;
  domain.execute(new SetCommand(domain, object, object.eClass().getEStructuralFeature(feature)!, value));
}

/** Answers every question the same way, and notes what was asked. */
export function answering(yes: boolean): { confirm: (asked: EDocumentDiagnostic) => Promise<boolean>; asked: string[] } {
  const asked: string[] = [];
  return {
    asked,
    confirm: async ({ message }) => {
      asked.push(message);
      return yes;
    },
  };
}

export async function until(isTrue: () => boolean): Promise<void> {
  for (let i = 0; i < 500 && !isTrue(); i++) {
    await new Promise((resolve) => setTimeout(resolve, 20));
  }
  if (!isTrue()) {
    fail("It didn't happen in 10 seconds");
  }
}
