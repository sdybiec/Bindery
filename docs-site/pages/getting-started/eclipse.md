# Set up Eclipse

You can work on Bindery, or on an application that builds against Bindery's source, in an Eclipse that has the plug-in, EMF, Maven and Git tools and Bindery's target platform. The Eclipse Installer sets all of that up from one link.

## With the Eclipse Installer

1. Download and start the [Eclipse Installer](https://www.eclipse.org/downloads/packages/installer).
2. Switch to Advanced Mode from its menu (the three bars at the top right).
3. Drag this link onto the Installer's title bar, or copy it and choose Apply Configuration from the menu:

    ```
    https://raw.githubusercontent.com/sdybiec/Bindery/main/releng/BinderyConfiguration.setup
    ```

4. Choose where to install, then Next and Finish.

The configuration, [`releng/BinderyConfiguration.setup`](../../../releng/BinderyConfiguration.setup), installs the Eclipse for RCP and RAP Developers 2025-09 package with EMF, m2e and EGit, and requires a Java 21 runtime. When Eclipse first starts, the project setup, [`releng/Bindery.setup`](../../../releng/Bindery.setup):

- clones the repository from GitHub;
- imports every project into four working sets: Bindery, Bindery Engines, Bindery Tests and Bindery Examples;
- makes `releng/bindery.target` the active target platform, which downloads Cambium, Tessera, Vellum's and EMFStore's clients the first time;
- sets UTF-8 and Unix line endings, as the build expects.

### Into an Eclipse you already have

Choose File > Import > Oomph > Projects into Workspace. Add `releng/Bindery.setup` with the "+" button under GitHub Projects (paste `https://raw.githubusercontent.com/sdybiec/Bindery/main/releng/Bindery.setup`), check it, pick the `main` stream, and finish the wizard. Your Eclipse needs the plug-in development tools, EMF and Java 21; the setup adds what's missing.

## By hand

1. Install Eclipse for RCP and RAP Developers 2025-09, and a Java 21 JDK.
2. Clone `https://github.com/sdybiec/Bindery.git`.
3. Choose File > Import > General > Existing Projects into Workspace, select the clone, check **Search for nested projects**, and import everything.
4. Open `releng/bindery.target` and click **Set as Active Target Platform**.

Each project's `.classpath` and `.settings` pin it to Java 21 and UTF-8 source, as the Maven build compiles it. CI checks that every bundle has them (`tools/check_eclipse_projects.py`).

## Build from the command line

The Maven build compiles everything, runs the tests, and writes the p2 repository and the showcase products:

```bash
mvn clean verify
```

The UI tests open dialogs, so on Linux without a display run it under Xvfb:

```bash
xvfb-run -a mvn clean verify
```

[Contribute](../contribute/index.md) has more on the build, the tests and the checks CI runs.
