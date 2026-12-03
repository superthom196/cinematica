"""The TV app's update: the APK of the release this server is, handed out here.

The TV app asks GET /api/apps when its Settings open. When the server's
version is newer than the app's and the server has that version's APK, the app
offers Update, downloads the APK from GET /api/apps/files/<name> and installs it
over itself.

The APK travels with the release. The installer puts it in apps/ beside these
scripts (install.sh --tv-apk FILE), so the server never asks GitHub or any other
forge for it: a server hands its TVs exactly the APK its own release came
with, wherever that release came from, and one with no APK offers no update.

  VERSION                              the release this install is, written by
                                       deploy/package.sh into the tarball
  apps/Cinematica-TV-<VERSION>.apk     the TV app of that same release

An APK of any other version in apps/ is never offered: the server and the TV
app move together, one release at a time.

Stdlib only, like the rest of the server.
"""
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
FILES_PATH = "/api/apps/files/"
APK_TYPE = "application/vnd.android.package-archive"

# A version is a plain release name: it becomes part of a file name and a URL.
_VERSION = re.compile(r"^[0-9A-Za-z][0-9A-Za-z._-]{0,63}$")


def version(here=None):
    """This install's release, from VERSION; None when there is none (a
    checkout of the repo, or a file that does not hold a plain version)."""
    try:
        with open(os.path.join(here or HERE, "VERSION")) as f:
            v = f.read().strip()
    except OSError:
        return None
    return v if _VERSION.match(v) else None


def tv_apk_name(v):
    return "Cinematica-TV-%s.apk" % v


def _apk_path(here=None):
    """The current release's APK on disk, or None."""
    v = version(here)
    if v is None:
        return None
    path = os.path.join(here or HERE, "apps", tv_apk_name(v))
    return path if os.path.isfile(path) else None


def listing(here=None):
    """GET /api/apps: this server's version, and the files it can hand out."""
    files = {}
    path = _apk_path(here)
    if path is not None:
        name = os.path.basename(path)
        files["tv"] = {"name": name, "size": os.path.getsize(path), "url": FILES_PATH + name}
    return {"version": version(here), "files": files}


def local(name, here=None):
    """The file behind GET /api/apps/files/<name>, or None. Only the current
    release's APK is ever served, so no other name reaches the file system."""
    path = _apk_path(here)
    if path is None or name != os.path.basename(path):
        return None
    return path
