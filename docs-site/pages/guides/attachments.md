# Attachments

An attachment is unstructured content, such as an image, a PDF or a binary blob, that belongs to an element of your model. The element holds a small value that names the content; the engine stores the content itself, apart from the model. The same values and the same API work on every engine (FS-04, SH-05), so a model with attachments moves between engines with Save On... like any other.

## Model an attachment

Declare an attribute whose type is the `Attachment` data type of Bindery's types package, `http://www.humanfactor.com/bindery/types/1.0.0`, which lives in `com.humanfactor.emf.bindery.core`. The showcase's Library model does this for a book's cover and files:

```xml
<eStructuralFeatures xsi:type="ecore:EAttribute" name="cover"
    eType="ecore:EDataType platform:/plugin/com.humanfactor.emf.bindery.core/model/types.ecore#//Attachment"/>
<eStructuralFeatures xsi:type="ecore:EAttribute" name="files" unique="false" upperBound="-1"
    eType="ecore:EDataType platform:/plugin/com.humanfactor.emf.bindery.core/model/types.ecore#//Attachment"/>
```

In your GenModel, list `platform:/plugin/com.humanfactor.emf.bindery.core/model/types.genmodel` among the used gen packages. Your generated code then calls `BinderyTypesPackage` (with `BinderyTypesPackage.Literals.ATTACHMENT`) and `BinderyTypesFactory`, whose factory reads and writes the value's text form. The types package has no edit code of its own, so a generated edit or editor plug-in needs nothing more. `BinderyTypes` keeps short names (`NS_URI`, `ATTACHMENT`) for code that only needs to recognize the type.

The attachment belongs to its element: deleting the element drops it, and copying the element copies the value, not the content. If you need more about an attachment, such as a caption, wrap it in a class of your own, such as `Figure { caption : String; image : Attachment }`.

## The value

An `EDocumentAttachment` is immutable and small: the content's SHA-256 digest (64 lowercase hex digits), its size in bytes, its media type without parameters, such as `image/png`, and an optional suggested file name. Two values with the same digest and size have the same content, which an engine stores once.

The data type writes a value in one of two text forms:

| Form | Text |
| --- | --- |
| Reference | `sha256:<digest>;size=<bytes>;type=<media type>;name=<name>`, the name percent-encoded and left out when there is none |
| `data:` URI | `data:<media type>;name=<name>;base64,<content>`, which carries the content itself |

Engines write references. A value read in the `data:` form is held like newly created content, and the next Save stores the content and writes the value as a reference.

## Create and read content

`EDocument.getAttachments()` returns the document's `EDocumentAttachments`. Create a value from the content, set it with an ordinary command, and save:

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#attachments -->
```java
// Store the content with the document, and set the value it returns like any other.
EDocumentAttachment cover = document.getAttachments().create(coverFile, "image/png", "moby-dick.png");
domain.getCommandStack().execute(SetCommand.create(domain, book, LibraryPackage.Literals.BOOK__COVER, cover));
document.save(Map.of(), monitor);

// Read it back later, on any engine the document moves to.
try (InputStream content = document.getAttachments().read(book.getCover())) {
    byte[] bytes = content.readAllBytes();
```

- `create(content, mediaType, name)` reads the stream to the end and closes it, computes the digest, holds the content for the next Save, and returns the value. With no media type, Bindery guesses one from the name's extension, or uses `application/octet-stream`. Creating a value doesn't change the model; on a read-only document it fails with [EDOC-402](../reference/errors.md#edoc-402).
- `read(value)` returns the content as an `InputStream`, which you close, from the engine's store or from content created since the last Save. Content that is gone, or whose size differs from the value's, fails with [EDOC-305](../reference/errors.md#edoc-305).
- `contains(value)` says whether the engine has the value's content.

Content is never changed in place. To replace an attachment, create a new value and set it; to remove one, unset the attribute. These are model edits: Undo reverses them and they make `isSaveNeeded()` true.

If Save can't store some value's content, for example because the value was copied from another document that was never given it, Save fails with [EDOC-404](../reference/errors.md#edoc-404) and doesn't save the model, so a saved model never refers to content that isn't stored.

## Where each engine keeps content

| Engine | Where content lives | Notes |
| --- | --- | --- |
| XMI | The sibling folder `<document>.attachments/`, such as `Orders.library.attachments/`, one file per digest | Save writes each new file to a temporary name, then renames it to its digest. A partitioned document uses the same folder, beside its partition folder. The namespace doesn't list the folder. |
| Vellum | Vellum blobs named by the same digest; a `File` node beside the model names each digest the model uses | Save keeps new content in the local workspace (`attachments/pending`), so it works offline; Commit and Sync upload it first, then commit. Read content is cached in `attachments/cache`. |
| EMFStore | Files of the project through EMFStore's file transfer, named by digest | Save queues new content for upload; Commit and Sync upload the queue before they commit. |
| CDO | Binary resources named by digest in the repository's hidden folder `.bindery/attachments` | CDO stores identical content once per repository. In offline mode the content is in the local copy and reaches the server with Commit. |

Open reads no content on any engine; content is read when you ask for it. A shared engine fetches content its local store doesn't have from the server and keeps a copy. Vellum and EMFStore fail Commit and Sync with EDOC-404, and commit nothing, when content can't be uploaded, for example because Vellum's server refuses it as larger than it accepts.

## Save As..., Save On... and export

On XMI, **Save As...** copies only the content the document still uses to the new document's folder: content in use is that of every value in the loaded objects, unsaved changes included, and for a partitioned document every digest named in the text of its stored partitions that aren't loaded. Unused content stays behind in the original's folder, which is left as it was. The document keeps reading from that folder, so an Undo after Save As... that brings back an old value can still save it. If the folder can't be copied, Save As... fails with EDOC-401.

**Save On...** (SPI-09) gives the target engine the content of every attachment value: the original's `EDocumentAttachments` is passed to New as `EDocumentAttachments.OPTION_CONTENT_SOURCE`. Content the target can't store fails Save On... with EDOC-404, and the original is unchanged. See [Moving documents between engines](moving-documents.md).

To hand one self-contained XMI file to another tool, Save As... or Save On... to XMI with `XmiDocumentEngine.OPTION_INLINE_ATTACHMENTS` set to `true`. Every value is then written in the `data:` form. It applies only when the result is one file, since a partitioned result keeps references. Base64 makes the file about a third larger than its content, and it is written in memory, so use it for small attachments.

## Remove unused content

Save never deletes content, because the undo history can bring back a value whose content would be gone. Deleting content no value uses any more is a separate, explicit step, `EDocumentAttachments.removeUnused()`, which the Remove Unused Attachments command of `com.humanfactor.emf.bindery.ui` offers.

- Check `canRemoveUnused()` first. Where it is false, `removeUnused()` throws `UnsupportedOperationException`.
- The document must be open, writable and have nothing unsaved; otherwise it throws `IllegalStateException`.
- It finds the content in use from the stored document, so it loads no partition. When in doubt it keeps content: it can keep too much, never too little.
- It empties the command stack, so Undo can never bring back a value whose content is gone, and returns an `EDocumentAttachments.Removed` with the number of contents removed (`count()`) and their total size (`bytes()`).

| Engine | `removeUnused()` |
| --- | --- |
| XMI | Deletes unused files, and files a crashed Save left half-written. A file it can't delete stays, the rest go, and it fails with [EDOC-406](../reference/errors.md#edoc-406). |
| Vellum | Removes the `File` nodes of unused digests and drops their content from the local workspace; the removal is a change the next Commit sends. The server keeps a blob while any version in the project's history names it, so this frees no server storage. |
| EMFStore | Not offered yet. |
| CDO | Not offered, online or offline: content is shared by every document in the repository, so finding unused content is a repository operator's task. |

## In the browser

The browser's `EDocumentAttachments` has the same methods, as promises, with `Blob` content. See [XMI in the browser](../browser/xmi.md#attachments) and [Vellum in the browser](../browser/vellum.md#attachments).

The full rules are in [02-engines.md](../../../docs/spec/02-engines.md), Attachments (FS-04), and in each engine's Attachments section.
