#!/usr/bin/env python3
"""find.py <uiautomator dump> <text>: the middle of the thing that says that, as "x y"."""
import re, sys
import xml.etree.ElementTree as ET

for n in ET.parse(sys.argv[1]).iter("node"):
    if sys.argv[2] in (n.get("text"), n.get("content-desc")):
        a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds")))
        print((a + c) // 2, (b + d) // 2)
        sys.exit(0)
sys.exit(1)
