# Try the showcase

The showcase is a small application that edits libraries of books with Bindery. It's the quickest way to see what each engine does, and its source is a worked example of an application built on Bindery.

## On the desktop

The showcase is an Eclipse application. The same generated editor opens, saves and moves libraries between XMI files and Vellum, CDO and EMFStore servers that the application runs itself, on localhost, in its **Demo Servers** view.

1. Build Bindery (`mvn clean verify`), or download a showcase archive from a recent CI run's artifacts on GitHub (kept for two weeks).
2. Unpack the archive for your system from `examples/com.humanfactor.emf.bindery.examples.product/target/products`:
    - `bindery-showcase-linux.gtk.x86_64.tar.gz`
    - `bindery-showcase-win32.win32.x86_64.zip`
    - `bindery-showcase-macosx.cocoa.aarch64.tar.gz`
3. Run `bindery-showcase`. The archives include a Java runtime. They aren't signed, so macOS and Windows warn before they open them.

On first start, the showcase creates a project called Showcase with two libraries:

- **Classics**: eight books with their covers as [attachments](../guides/attachments.md).
- **Large**: 2,000 books, written partitioned with Tessera, one partition per book ([Large models](../guides/large-models.md)).

The demo servers listen on these addresses. Vellum and EMFStore ask you to sign in as `demo` with the password `demo`; CDO asks nothing.

| Server | Port | New documents go to |
| --- | --- | --- |
| Vellum | 47801 | `vellum://localhost:47801/<name>/<name>` |
| CDO | 47802 | `cdo://localhost:47802/library/<name>` |
| EMFStore | 47803 | `emfstore://localhost:47803/new/<name>`; once shared, the project's ID and `<name>` |

Things to try:

- Open Classics, change a title, and choose File > Save On... to put it on the Vellum server. Change it again, Save, then choose File > Commit to send the change to the server.
- Use File > Save On... again to move the library to CDO or EMFStore, covers included, and File > Open From... to bring one back.
- With the library on the Vellum server, choose Showcase > Show in Web Catalog. A web page shows its books and follows each commit ([Replicas](../guides/replicas.md)).
- Open Large: its 2,000 books are stored one per file, and it opens as one library.

Its workspace is `bindery-showcase-workspace` in your home folder.

## In the browser

The browser showcase edits the same libraries in a web page, with Bindery's browser packages on [Sapwood](https://github.com/sdybiec/Sapwood). Open it at [sdybiec.github.io/Bindery/showcase/](https://sdybiec.github.io/Bindery/showcase/).

- It creates the Classics in the browser's own storage, and opens libraries from a folder you pick (Chrome and Edge).
- While the desktop showcase runs, it opens, commits and updates the libraries on the desktop's Vellum server, and tells you when someone else commits. Your browser may first ask whether the page may reach devices on your local network; allow it.

To run it yourself, see [Vellum in the browser](../browser/vellum.md) and the showcase's source in [`examples/showcase-web`](../../../examples/showcase-web).

## Where the code is

| Part | Source |
| --- | --- |
| The Library model and its generated editor | [`examples/com.humanfactor.emf.bindery.examples.library`](../../../examples/com.humanfactor.emf.bindery.examples.library) |
| The application, demo servers and samples | [`examples/com.humanfactor.emf.bindery.examples.showcase`](../../../examples/com.humanfactor.emf.bindery.examples.showcase) |
| The product and its archives | [`examples/com.humanfactor.emf.bindery.examples.product`](../../../examples/com.humanfactor.emf.bindery.examples.product) |
| The web catalog, a server application on a replica | [`examples/com.humanfactor.emf.bindery.examples.catalog`](../../../examples/com.humanfactor.emf.bindery.examples.catalog) |
| The browser showcase | [`examples/showcase-web`](../../../examples/showcase-web) |
