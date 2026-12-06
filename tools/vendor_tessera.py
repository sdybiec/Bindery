"""Vendor a Tessera build into releng/vendor until Tessera 2.0.0 is released (FS-03).

Usage: python3 tools/vendor_tessera.py <tessera-checkout> releng/vendor

Builds the jar in a clean Tessera checkout (`mvn package -DskipTests`; Tessera's own CI runs
its tests), stamps the bundle version with the commit (2.0.0 becomes 2.0.0.v<yyyyMMddHHmm>-<sha>,
so each vendored build is a distinct version and no Tycho or p2 cache serves a stale one),
replaces any jar already vendored, and records the commit in releng/vendor/tessera.properties.
"""
import os, re, subprocess, sys, zipfile

SYMBOLIC_NAME = "com.humanfactor.emf.partitioning"


def git(checkout, *args):
    return subprocess.run(["git", "-C", checkout, *args], check=True, capture_output=True,
                          text=True).stdout.strip()


def main(checkout, vendor):
    if git(checkout, "status", "--porcelain"):
        sys.exit(f"{checkout} has uncommitted changes; vendor a commit, not a working tree")
    sha = git(checkout, "rev-parse", "HEAD")
    stamp = git(checkout, "log", "-1", "--format=%cd", "--date=format:%Y%m%d%H%M")
    subprocess.run(["mvn", "-B", "-q", "-ntp", "-DskipTests", "package"], cwd=checkout,
                   check=True)

    pom = open(os.path.join(checkout, "pom.xml"), encoding="utf-8").read()
    version = re.search(r"<artifactId>partitioning</artifactId>\s*<version>([^<]+)</version>",
                        pom).group(1)
    built = os.path.join(checkout, "target", f"partitioning-{version}.jar")
    with zipfile.ZipFile(built) as z:
        manifest = z.read("META-INF/MANIFEST.MF").decode("utf-8")
    old = re.search(r"^Bundle-Version: (\S+)\r?$", manifest, re.M)
    if not old or not re.search(rf"^Bundle-SymbolicName: {re.escape(SYMBOLIC_NAME)}\r?$",
                                manifest, re.M):
        sys.exit(f"{built} is not the {SYMBOLIC_NAME} bundle; vendor a commit that has the OSGi manifest")
    bundle_version = f"{old.group(1)}.v{stamp}-{sha[:7]}"
    manifest = manifest.replace(old.group(0), f"Bundle-Version: {bundle_version}", 1)

    os.makedirs(vendor, exist_ok=True)
    for name in os.listdir(vendor):
        if name.startswith(SYMBOLIC_NAME + "_") and name.endswith(".jar"):
            os.remove(os.path.join(vendor, name))
    target = os.path.join(vendor, f"{SYMBOLIC_NAME}_{bundle_version}.jar")
    with zipfile.ZipFile(built) as src, zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as dst:
        for info in src.infolist():  # same order, so the manifest stays first
            data = manifest.encode("utf-8") if info.filename == "META-INF/MANIFEST.MF" else src.read(info)
            dst.writestr(info, data)

    with open(os.path.join(vendor, "tessera.properties"), "w", encoding="utf-8", newline="\n") as f:
        f.write("# Written by tools/vendor_tessera.py. Tessera 2.0.0 is not released yet (FS-03).\n")
        f.write("repository=https://github.com/sdybiec/EMF-Model-Partitioning\n")
        f.write(f"commit={sha}\n")
        f.write(f"bundle.version={bundle_version}\n")
    print(target)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
