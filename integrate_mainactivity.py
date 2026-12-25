#!/usr/bin/env python3
"""Safely add the AURA Discover entry points to the existing MainActivity.kt.

Run this script from the root of the AURA-TV Android project.
It checks every required insertion point before writing and makes a backup.
"""
from pathlib import Path
import shutil
import sys

main_file = Path("app/src/main/java/com/aura/tv/MainActivity.kt")
if not main_file.is_file():
    print(f"ERROR: Could not find {main_file}.")
    print("Run this script from the AURA-TV project root, or adjust main_file in the script.")
    sys.exit(1)

source = main_file.read_text(encoding="utf-8")
updated = source
changes = []

# 1. Import the new Activity.
import_line = "import com.aura.tv.discover.DiscoverActivity"
if import_line not in updated:
    anchor = "import android.widget.Toast"
    if updated.count(anchor) != 1:
        print("ERROR: Expected one 'import android.widget.Toast' anchor; no files changed.")
        sys.exit(1)
    updated = updated.replace(anchor, anchor + "\n" + import_line, 1)
    changes.append("Added DiscoverActivity import")

# 2. Add the top-bar action immediately after the spacer.
new_pill = '        topBar.addView(actionPill("Discover") { openDiscover() }, pillParams())'
if new_pill not in updated:
    anchor = (
        '        topBar.addView(View(this), LinearLayout.LayoutParams(0, WRAP, 1f))\n'
        '        topBar.addView(actionPill("Inputs") { openInputs() }, pillParams())'
    )
    if updated.count(anchor) != 1:
        print("ERROR: Could not uniquely locate the top-bar insertion point; no files changed.")
        sys.exit(1)
    replacement = anchor.replace(
        '        topBar.addView(actionPill("Inputs") { openInputs() }, pillParams())',
        new_pill + '\n        topBar.addView(actionPill("Inputs") { openInputs() }, pillParams())',
    )
    updated = updated.replace(anchor, replacement, 1)
    changes.append("Added Discover top-bar pill")

# 3. Add DPAD RIGHT from the neutral home anchor; preserve the existing LEFT branch.
right_branch = '''                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (focus === homeAnchor) {
                        openDiscover()
                        return true
                    }
                }
'''
if "KeyEvent.KEYCODE_DPAD_RIGHT -> {" not in updated:
    anchor = "            when (event.keyCode) {\n                KeyEvent.KEYCODE_DPAD_LEFT -> {"
    if updated.count(anchor) != 1:
        print("ERROR: Could not uniquely locate the DPAD navigation block; no files changed.")
        sys.exit(1)
    replacement = "            when (event.keyCode) {\n" + right_branch + "                KeyEvent.KEYCODE_DPAD_LEFT -> {"
    updated = updated.replace(anchor, replacement, 1)
    changes.append("Mapped DPAD RIGHT from homeAnchor to Discover")

# 4. Add the launcher function before the existing Inputs helper.
if "private fun openDiscover()" not in updated:
    anchor = "    private fun openInputs() {"
    if updated.count(anchor) != 1:
        print("ERROR: Could not uniquely locate openInputs(); no files changed.")
        sys.exit(1)
    method = '''    private fun openDiscover() {
        try {
            startActivity(Intent(this, DiscoverActivity::class.java))
        } catch (_: Exception) {
            showToast("AURA Discover could not be opened")
        }
    }

'''
    updated = updated.replace(anchor, method + anchor, 1)
    changes.append("Added openDiscover() launcher function")

if not changes:
    print("AURA Discover integration is already present. No changes made.")
    sys.exit(0)

backup = main_file.with_name(main_file.name + ".discover.bak")
if backup.exists():
    print(f"ERROR: Backup already exists: {backup}")
    print("Move or rename that backup before rerunning. No files changed.")
    sys.exit(1)

shutil.copy2(main_file, backup)
main_file.write_text(updated, encoding="utf-8")
print("AURA Discover was added to MainActivity.kt:")
for change in changes:
    print(f"  - {change}")
print(f"Original backup: {backup}")
