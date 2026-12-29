#!/usr/bin/env python3
"""Detect an Android ANR dialog from one UI Automator hierarchy.

The exit statuses are intentional: 0 means a dialog was found, 1 means no dialog
was found, and 2 means the hierarchy could not be inspected.  Callers must not
treat status 2 as proof that no dialog is present.
"""

from collections.abc import Iterator
import sys
import xml.etree.ElementTree as ET

from ui_tap import dump_xml, node_values


ANR_MARKERS = ("isn't responding", "isn’t responding")


def _visible_values(root: ET.Element) -> Iterator[str]:
    for node in root.iter("node"):
        if node.get("visible-to-user", "true").casefold() == "false":
            continue
        yield from node_values(node)


def _is_anr_value(value: str) -> bool:
    folded = value.casefold()
    return any(marker in folded for marker in ANR_MARKERS)


def find_anr_label(xml: str) -> str | None:
    """Return the first visible-looking ANR label in a hierarchy, if any."""
    values = _visible_values(ET.fromstring(xml))
    return next((value for value in values if _is_anr_value(value)), None)


def main() -> int:
    try:
        label = find_anr_label(dump_xml())
    except Exception as error:
        print(f"Could not inspect for an ANR dialog: {error}", file=sys.stderr)
        return 2
    if label is None:
        return 1
    print(label)
    return 0


if __name__ == "__main__":
    sys.exit(main())
