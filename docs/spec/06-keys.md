# Business keys

**Status: partly built.** `com.humanfactor.emf.bindery.keys` has the key policy and the check for duplicates, and the Vellum, EMFStore and CDO engines use them (SH-10 in [02-engines.md](02-engines.md), EDOC-708 in [03-errors.md](03-errors.md)). `com.humanfactor.emf.bindery.ui` has the dialog that asks the user (01-base-spi.md, Deciding duplicate keys). `com.humanfactor.emf.bindery.engine.cdo.server` has the check for a CDO server. The browser's `web/` package has the policy and the check too, and its Vellum engine the conflicts ([05-browser.md](05-browser.md), Business keys). XMI and project settings are still to come; those pages say what Bindery does now. "Decisions" and "To settle while building", at the end, list what was decided and what the work has to answer.

A business key is what people use to tell elements apart: a book's ISBN, or an employee's first and last name within a department. Ecore declares one with `EReference.eKeys`. This page says how Bindery's engines find two elements with the same key when users work at once, and how a project says what to do about it.

**In short:**

- `eKeys` in the metamodel is the default. An annotation, then project settings, can override it.
- A key is never an element's identity. Engines go on tracking elements by their own IDs.
- One check, in Bindery, compares the merged model on every engine. Servers add their own check, for clients that skip it.
- A duplicate is a warning unless the project says otherwise.

## What EMF does with eKeys

Checked against EMF 2.40, with a dynamic model whose containment reference `es` has the keys `first` and `last`:

| Behavior | Result |
| --- | --- |
| Uniqueness | Reported by validation only, as an error, within one owner's list. Nothing stops a duplicate from being added. |
| Empty keys | Count as values: two elements with both keys unset are duplicates. |
| Text | Compared exactly: `Ann` and `ann` differ. |
| Saved references | Written by key, such as `//@es[first='Ann',last='Lee']`, unless the element has an ID. |
| Renaming | A reference saved elsewhere under the old key no longer resolves. |
| Two elements with one key | The path of the second finds the first. |
| Lookup by key | None generated. EMF's templates only register the keys, and resolving a path is the only lookup found. |

So `eKeys` says what should be unique, but doesn't enforce it, and a path made from a key is only as stable as the key.

## Where each project stands

| Project | Today |
| --- | --- |
| Vellum 1.4.0 | Reads `eKeys`, within one owner's list and with all of a composite key. A merge that would leave two elements with one key, when neither user had such a pair, is a hard conflict; keys that are both unset are not. Its server records a duplicate, or refuses one a commit introduces where the project refuses metamodel violations, and there unset keys do count, as in EMF. Its older key rule, one attribute compared across the project, is separate. |
| EMFStore 2.3 (the fork) | Its client reports duplicate `eKeys` after an update, before a commit and in a sync, within one owner's list and compared exactly, and says which elements each side added or changed. It never stops anything, and doesn't read the annotation. An `ESSyncObserver` can repair the model between a sync's update and its commit. |
| CDO | No use of `eKeys` found in the bundles checked. It has merge hooks on the client and a write access handler on the server. |
| Bindery | Doesn't use `eKeys` itself. A conflict (SH-09) is about one element, so it can't describe two elements that share a key: on Vellum, one is listed as a conflict on my element with no feature in common. |
| Vernacular | Shows EMF's validation error for a duplicate. Its own `uniqueBy` rule takes one attribute and is separate from `eKeys`. |
| Sapwood | Validates `eKeys`, and reads and writes paths made from them as EMF does. The paths came after 0.5.2, so they aren't on npm yet. |

## Fix first

These were defects, whatever was decided about the rest.

1. **Sapwood and keyed paths.** *Fixed in Sapwood, after 0.5.2.* Up to 0.5.2, given `//@es[first='Ann',last='Lee']`, Sapwood fails with "class 'D' has no feature…", so a browser app can't open some files the desktop saved. It writes `//@es.0` for the same reference, which breaks WEB-03: the browser must write what the desktop writes, byte for byte. Bindery's browser packages need the first version on npm that has the fix.
2. **Vellum's scope.** *Fixed in Vellum 1.4.0*, which compares `eKeys` within one owner's list: an Ann Lee in each of two departments is allowed.
3. **Vellum's composite keys.** *Fixed in Vellum 1.4.0*, which compares every key of `eKeys` together. `FeatureConflictPolicy.uniqueKey` still takes one attribute, and is a separate rule.

## The key policy

Each many-valued reference has at most one key policy:

| Setting | Values | Default |
| --- | --- | --- |
| Keys | One or more single-valued attributes of the target class | The reference's `eKeys` |
| Scope | `owner`, `document` | `owner` |
| Comparison | `exact`, `ignoreCase`, `normalized` (ignores case, and leading, trailing and repeated spaces) | `exact` |
| Empty keys | `ignore`, `compare` | `ignore` |
| On a duplicate | `allow`, `warn`, `conflict`, `reject` | `warn` |

- **Scope.** `owner` compares the elements of one owner's list. `document` compares the elements of that reference across the document.
- **Empty keys.** `ignore` skips an element when all its keys are unset or blank, because a new, unnamed element isn't a duplicate. An element with only some keys set is still compared. `compare` is EMF's own behavior.
- **On a duplicate.** `allow` reports nothing. `warn` reports it and lets the commit through. `conflict` makes the user decide before the commit. `reject` never commits a duplicate.

**Where it comes from.** Each source overrides the ones before it, setting by setting:

1. **The metamodel:** `eKeys`, with the defaults above.
2. **An annotation** on the reference in the `.ecore`, for what the model's designer knows. It extends the one Vellum reads today, `http://humanfactor.com/emf/conflict`, whose `key` detail takes several names separated by spaces, with new details `key.scope`, `key.compare`, `key.empty` and `key.onDuplicate`. `key` works without `eKeys` too: the check is the same, and saved references are not written by key.
3. **Project settings,** stored with the shared project, for a model the project doesn't own or a rule only this project needs. Every client and the server read the same settings. They can loosen a rule or turn it off, as well as tighten it. Vellum already keeps key rules this way.
4. **Code:** a policy provider given to Open, for rules the settings can't express. A server doesn't see it, so it can only make a rule stricter for that client. The values in the table above run from the loosest to the strictest, and a looser one from code changes nothing. Code can give a reference keys only when it has none.

A mistake, such as a key that is missing or many-valued, a value that isn't in the table, or keys on a single-valued reference, is reported when the document opens, as a warning on its root resource. Everything that source says about that reference is then ignored, and the sources before it stand, so a mistake never leaves half a rule.

**In code.** `EDocumentKeyPolicies` works out each reference's `EDocumentKeyPolicy`. The project's settings and the application's code each reach it as a function that gives a reference's `EDocumentKeySettings`, so it doesn't matter where an engine keeps them. `getProblems(packages)` lists the mistakes. `EDocumentKeySettings.parse` reads settings from the annotation's details, and project settings use the same names and values.

```xml
<eStructuralFeatures xsi:type="ecore:EReference" name="employees" upperBound="-1"
    eType="#//Employee" containment="true" eKeys="#//Employee/firstName #//Employee/lastName">
  <eAnnotations source="http://humanfactor.com/emf/conflict">
    <details key="key.compare" value="normalized"/>
    <details key="key.onDuplicate" value="conflict"/>
  </eAnnotations>
</eStructuralFeatures>
```

## Finding duplicates

**Check the merged model, not pairs of changes.** Vellum's client rule compares two additions. A duplicate can also come from a rename, a move, an undo, or two commits that were never merged together. Bindery instead checks the whole model after Update has merged and again before Commit. One implementation then serves every engine, and it finds a duplicate however it arose, and those that were already there.

**A bundle of its own.** The policy and the check are in `com.humanfactor.emf.bindery.keys`, which needs only EMF's core. Bindery's engines use it, and so can a CDO server and an application's validation, neither of which should need EMF.Edit. `EDocumentKeyCheck` has two calls:

- `check(roots)` looks at a whole document, and gives an `EDocumentDuplicateKey` for each key that several elements have.
- `checkLists(owner)` looks at one element's own lists, for a form, or for an engine that shouldn't load the rest. It leaves out references compared across the document.

**What is compared.** One element that is in several lists is one element, not a duplicate. The check loads no resources: an element held as a proxy is compared only if its resource is loaded. Text is compared as the policy says, and other values exactly. A text that is unset and one that is empty differ, as in EMF, unless all of an element's keys are unset or blank and empty keys are ignored.

**Servers check too.** A check on the client can't cover a client that doesn't run it. It also isn't enough for an online engine, where two users can commit to different elements at the same moment.

| Engine | On the client | On the server |
| --- | --- | --- |
| XMI | Before Save, as a warning | None |
| Vellum | After Update and before Commit. Commit refuses a stale base (EDOC-703), so clients that check can't race each other. | `KeyedUniquenessConstraint`, extended with scope and composite keys. It reports duplicates after the commit; refusing them would be new. Its own `eKeys` check stays as it is: a project that refuses metamodel violations refuses a duplicate a commit introduces, whatever the policy says. |
| EMFStore | As Vellum, with Bindery's policy in place of EMFStore's own report. EMFStore's sync updates and commits in one call, so there the check is an `ESCommitCheck`, which the fork has since version 2.4. Automatic repairs can run in an `ESSyncObserver`. | None at first |
| CDO, online | Before Commit, on the lists that are loaded | A check in the repository's `WriteAccessHandler`, before the commit, in a repository that serializes its commits |
| CDO, offline mode | As Vellum | As CDO online |

**What the prototype of CDO's server check showed** (CDO 4.28, with its memory store and an H2 database). The check is built, as 02-engines.md, CDO engine, describes:

- **It works only if the repository serializes its commits.** By default CDO locks just the elements a commit changes while the handler runs. Two users who each rename a different element to the same key share no lock, so both passed the check and the duplicate was stored. Two users who add to the same list do share one, and the second was refused as a conflict (EDOC-701). With CDO's repository property `serializeCommits` set to `true`, the lock, the check and the commit are one step, and the second rename was refused. That property is off by default, so the check refuses to start in a repository without it, rather than seem to protect it.
- **Serializing costs little.** Four users committing one change each, over and over, to documents of their own on one machine managed about 880 commits a second either way. A check runs inside that step, so a slow one holds up everyone's commits.
- **The metamodel in the repository is enough.** CDO stores `eKeys` and annotations with the package, and a server without the application's metamodel applied the policy from them.
- **It reads only the lists a commit touches:** those of each element that is new or changed, and the one that contains it. A list of 10,000 took about 25 ms, and 155 ms when the server had to load it first. For lists that only refer to their elements, and for the scope `document`, the check reads the whole document, and only when a commit changes a key or a list they compare.
- **An old duplicate stops nobody.** The handler can see the model before the commit as well, so it can leave alone a duplicate the commit has no part in.
- **The client is told.** A refused commit fails with CDO's `ValidationException`, online and from offline mode, and the changes stay pending, so changing the key and committing again works. Bindery reports it as EDOC-708.
- **Test it on a database.** CDO's memory store keeps the record of a commit that was refused, so an offline copy then thinks it is behind the server (EDOC-703). With H2 it doesn't.

**Existing duplicates.** A document may already hold duplicates when a rule is added. They are reported as warnings whatever the policy says. Only a duplicate that this user's uncommitted changes create or keep in a merge can stop a commit, so adding a rule never locks people out of a document.

## Deciding a duplicate (SH-10)

Requirement: *SH-10: Finds elements that share a business key after a merge, and lets the user decide each.*

`EDocumentConflicts` gains a second list beside SH-09's, so existing code that reads `getConflicts()` is unaffected:

```java
/** Two or more elements of one reference that have the same key (SH-10). */
public record EDocumentKeyConflict(EReference reference, EObject owner, List<EAttribute> keys,
        List<Object> values, List<EObject> mine, List<EObject> theirs, boolean rejected) {

    public enum Resolution { KEEP_ALL, KEEP_MINE, KEEP_THEIRS, COMBINE }

    /** A feature the elements to combine have different values of. */
    public record Difference(EStructuralFeature feature, Object key, List<EObject> elements, boolean readOnly) {}
}
```

`owner` is null when the scope is `document`. `rejected` says that the policy is `reject`, so a dialog can tell the user that keeping all isn't enough. `EDocumentConflicts.getKeyConflicts()` lists them and `resolveKeys(choices)` decides them. To combine elements that differ, `getKeyDifferences(conflict)` says in what, and `resolveKeys(choices, values)` takes the element whose value to take for each.

| Choice | What it does |
| --- | --- |
| Keep all | Keeps every element. Under `reject`, one of them must be given a different key before the commit. |
| Keep mine | Deletes theirs, and points references to it at mine |
| Keep theirs | Deletes mine, and points references to it at theirs |
| Combine | Gives theirs what only mine has, then does as Keep theirs |

- **Never automatic.** Equal keys don't prove that two elements are the same thing. Two employees can both be named Ann Lee.
- **The survivor keeps its ID,** so its history and references from other documents still work. The other element's ID is gone, and references to it from documents that aren't open break. The dialog says so.
- **After a decision,** the changes stay uncommitted, as with SH-09. Unlike there, it is a command, so Undo takes it back.

### Combining

Theirs is kept, with its ID. When all the elements are mine, the first of them in the list is kept. The others of mine are combined into it: the kept one takes what only they have, references to them go to it, and they are deleted.

- **Single values.** A feature that is set on only one of them keeps that value, without asking. Whether it is set is EMF's `eIsSet`: a value equal to the default is unset, unless the feature is unsettable and was set.
- **Values that differ** are the user's to choose. Each is a `Difference` with one element for each different value, the kept one first. Attributes are compared by value, references by their target, and contained objects by their content. Nothing is chosen in advance: `resolveKeys` throws `IllegalArgumentException`, and changes nothing, while one is undecided.
- **Lists** are joined. The kept one's elements come first, then those only the others have, in their order. A value that both lists have isn't added again; one that a list has twice stays twice. Nothing is asked.
- **Contained objects** move to the kept one, with their IDs and the references to them. When two of them share a key and their list has a policy that says `conflict` or `reject`, they are a duplicate of their own, which `getKeyConflicts()` lists next.
- **A single contained object** that isn't taken is deleted, and references to it go to the one taken.
- **Maps** are joined by key. Two entries with one key and different values are a `Difference`, whose `key` says which.
- **Feature maps** are joined as lists are, entry by entry.
- **The keys** are the kept one's.
- **What can't be changed** stays as the kept one has it: a stored feature that isn't changeable, an ID attribute, and a feature its class doesn't have. If another element's value is lost that way, it is a `Difference` with `readOnly`, so that the user sees it. There is nothing to choose.
- **Derived and transient features** are left out, because they are computed again or aren't stored.
- **References between the elements** say nothing once they are one, so they are dropped. An element's reference to itself becomes the kept one's to itself.
- **Only a list that contains its elements** can have them combined. In one that only refers to them, combining would delete an element from another list. Combining is also refused where the kept one is inside one that would be deleted.
- **It is one command,** with the other choices of the same `resolveKeys`, so Undo takes it all back.

**Errors.** After Update, duplicates under `conflict` or `reject` count toward EDOC-702, Merge needed. A commit refused by the policy has a code of its own:

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-708 | Duplicate key | Error | Shared | {uri} has {count} {count:element/elements} with a key already in use. Nothing was sent. | Change the key, or choose which to keep, then commit |

## Applications and the browser

- **Validation.** EMF reports every `eKeys` duplicate as an error, even when the policy says `warn` or `allow`. An application that shows the policy's result should show it in place of EMF's, not beside it. Vernacular's validation does this for every reference that has a key policy.
- **Earlier warnings.** A form or new-object wizard can check a key as it is typed, before there is a conflict to resolve.
- **Editing the policy.** The annotation is part of the metamodel, so Vernacular's validation rules editor is a natural place for it.
- **The browser.** `web/` has the same policy and check in TypeScript ([05-browser.md](05-browser.md), Business keys), and `web-vellum/` the conflicts. [keys.json](keys.json) holds one set of examples, each a model's settings and a document with the expected policies, problems, duplicates, and document after keeping one or combining them. Both also combine, by the rules above. The Java and the TypeScript tests both run all of it, so a new rule gets its example there.

## Costs

- A check of a whole document took about 56 ms for 100,000 elements in memory with a two-part key in `owner` scope, and 85 ms with `document` scope and normalized text. That is quick enough before a commit, so Bindery doesn't keep track of which lists changed.
- On CDO, a check of the whole document would load it. There, `owner` checks only the lists that changed, and the client compares keys across the document only among loaded elements. The server's check reads the whole document for that.
- Neither needs a stored index. One is worth adding only if a measurement shows it.

## Order of work

1. Sapwood reads and writes keyed paths, with test documents written by Java EMF. *Done, to be published.*
2. Vellum's merge and server check read `eKeys`, with the owner's scope and composite keys. *Done in Vellum 1.4.0.*
3. Vellum's merge lets its caller say which references it asks about, so that `warn` and `allow` can be kept and a user isn't asked twice. *Done in Vellum 1.7.0.*
4. Bindery gets the policy and the check, then `EDocumentKeyConflict`, with SH-10 and EDOC-708, on the Vellum engine, and the dialog that decides them; then the EMFStore engine. *Done.*
5. Check keys on CDO, on the client and in the repository. *Done.*
6. Vernacular on the desktop: validation by the key policy, checks in forms and wizards, key conflicts in the conflict dialog, and the policy in the workbench.
7. The browser packages: the policy and the check, then the conflicts on the Vellum engine. Combine too. *Done.* Then Vernacular in the browser. Reading and writing files whose references use keys needs step 1 on npm; the rest doesn't.

## Decisions

1. **A duplicate is a warning** unless the model or the project says otherwise. Existing models declare `eKeys` without expecting it to stop anyone.
2. **A project may loosen the metamodel's rule** as well as tighten it, for a team that uses a model it doesn't own.
3. **The annotation is the one Vellum already reads,** `http://humanfactor.com/emf/conflict`, so there is only one to learn.
4. **Combine came later** than the other three, because it needs a choice for each value that differs. Three points were settled for it:
   - A value counts as missing when EMF says it isn't set.
   - A value that can't be changed stays as it is, and the user is shown what is lost.
   - Elements of a list that only refers to them can't be combined.
5. **Keyed paths are written as EMF writes them,** so desktop and browser files stay the same. They break when a key changes; a document whose elements have IDs avoids them.

## To settle while building

1. **Large documents on CDO.** Comparing keys across a document makes the server read all of it while other commits wait. If that proves too slow, a query or an index should replace it.
2. **Where EMFStore and CDO keep project settings.** Vellum has a place for them. Until the others do, a policy there comes from the metamodel and its annotation, which every client reads alike.
3. **The `key` detail on Vellum.** `EmfModelMapper.conflictPolicy` reads it as one attribute compared across the project, for applications that build that policy. Here it is several, compared within the policy's scope. Vellum has to read both ways alike before a project can rely on it.
