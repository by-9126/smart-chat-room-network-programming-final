#!/usr/bin/env python3
"""Build the dependency-free Smart Chat Room presentation as an OOXML .pptx."""

from __future__ import annotations

from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile
from xml.etree import ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "docs" / "slides.pptx"
EMU = 914400
WIDTH, HEIGHT = 13.333333 * EMU, 7.5 * EMU

P = "http://schemas.openxmlformats.org/presentationml/2006/main"
A = "http://schemas.openxmlformats.org/drawingml/2006/main"
R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
REL = "http://schemas.openxmlformats.org/package/2006/relationships"
CT = "http://schemas.openxmlformats.org/package/2006/content-types"

ET.register_namespace("p", P)
ET.register_namespace("a", A)
ET.register_namespace("r", R)

NAVY = "10243A"
BLUE = "1D4ED8"
CYAN = "0891B2"
TEAL = "0F766E"
GREEN = "15803D"
RED = "B91C1C"
INK = "172B4D"
MUTED = "52647A"
PALE = "F3F7FB"
WHITE = "FFFFFF"
LINE = "D9E3EF"


def q(ns: str, tag: str) -> str:
    return f"{{{ns}}}{tag}"


def inch(value: float) -> int:
    return round(value * EMU)


def group_tree(parent: ET.Element) -> None:
    nv = ET.SubElement(parent, q(P, "nvGrpSpPr"))
    ET.SubElement(nv, q(P, "cNvPr"), {"id": "1", "name": ""})
    ET.SubElement(nv, q(P, "cNvGrpSpPr"))
    ET.SubElement(nv, q(P, "nvPr"))
    grp = ET.SubElement(parent, q(P, "grpSpPr"))
    xfrm = ET.SubElement(grp, q(A, "xfrm"))
    ET.SubElement(xfrm, q(A, "off"), {"x": "0", "y": "0"})
    ET.SubElement(xfrm, q(A, "ext"), {"cx": "0", "cy": "0"})
    ET.SubElement(xfrm, q(A, "chOff"), {"x": "0", "y": "0"})
    ET.SubElement(xfrm, q(A, "chExt"), {"cx": "0", "cy": "0"})


class Slide:
    def __init__(self, number: int, title: str, kicker: str):
        self.number = number
        self.root = ET.Element(q(P, "sld"), {"showMasterSp": "0"})
        c_sld = ET.SubElement(self.root, q(P, "cSld"), {"name": title})
        self.tree = ET.SubElement(c_sld, q(P, "spTree"))
        group_tree(self.tree)
        self.next_id = 2
        self.box(0, 0, 13.333333, 7.5, fill=PALE, line=PALE)
        self.box(0, 0, 13.333333, 0.12, fill=CYAN, line=CYAN)
        self.text(0.65, 0.36, 12.0, 0.32, kicker.upper(), size=10, color=CYAN, bold=True)
        self.text(0.65, 0.78, 12.0, 0.66, title, size=28, color=NAVY, bold=True)
        self.text(0.66, 7.08, 11.7, 0.2, "SMART CHAT ROOM  |  NETWORK PROGRAMMING  |  2026", size=8, color=MUTED)
        self.text(12.18, 7.03, 0.5, 0.28, f"{number:02d}", size=10, color=CYAN, bold=True, align="r")

    def shape(self, x: float, y: float, w: float, h: float, *, geom="rect", fill=WHITE,
              line=LINE, line_width=12700, text=None, size=15, color=INK, bold=False,
              align="l", valign="ctr", margin=0.14, radius=False):
        sid = self.next_id
        self.next_id += 1
        sp = ET.SubElement(self.tree, q(P, "sp"))
        nv = ET.SubElement(sp, q(P, "nvSpPr"))
        ET.SubElement(nv, q(P, "cNvPr"), {"id": str(sid), "name": f"Shape {sid}"})
        ET.SubElement(nv, q(P, "cNvSpPr"), {"txBox": "1" if text is not None else "0"})
        ET.SubElement(nv, q(P, "nvPr"))
        sppr = ET.SubElement(sp, q(P, "spPr"))
        xfrm = ET.SubElement(sppr, q(A, "xfrm"))
        ET.SubElement(xfrm, q(A, "off"), {"x": str(inch(x)), "y": str(inch(y))})
        ET.SubElement(xfrm, q(A, "ext"), {"cx": str(inch(w)), "cy": str(inch(h))})
        prst = "roundRect" if radius else geom
        geom_el = ET.SubElement(sppr, q(A, "prstGeom"), {"prst": prst})
        ET.SubElement(geom_el, q(A, "avLst"))
        if fill:
            solid = ET.SubElement(sppr, q(A, "solidFill"))
            ET.SubElement(solid, q(A, "srgbClr"), {"val": fill})
        else:
            ET.SubElement(sppr, q(A, "noFill"))
        ln = ET.SubElement(sppr, q(A, "ln"), {"w": str(line_width)})
        if line:
            solid = ET.SubElement(ln, q(A, "solidFill"))
            ET.SubElement(solid, q(A, "srgbClr"), {"val": line})
        else:
            ET.SubElement(ln, q(A, "noFill"))
        if text is not None:
            body = ET.SubElement(sp, q(P, "txBody"))
            ET.SubElement(body, q(A, "bodyPr"), {"wrap": "square", "anchor": valign,
                                                    "lIns": str(inch(margin)), "rIns": str(inch(margin)),
                                                    "tIns": str(inch(margin)), "bIns": str(inch(margin))})
            ET.SubElement(body, q(A, "lstStyle"))
            for line_text in str(text).split("\n"):
                para = ET.SubElement(body, q(A, "p"))
                ET.SubElement(para, q(A, "pPr"), {"algn": align})
                run = ET.SubElement(para, q(A, "r"))
                rpr = ET.SubElement(run, q(A, "rPr"), {"lang": "en-US", "sz": str(size * 100),
                                                         "b": "1" if bold else "0"})
                solid = ET.SubElement(rpr, q(A, "solidFill"))
                ET.SubElement(solid, q(A, "srgbClr"), {"val": color})
                latin = ET.SubElement(rpr, q(A, "latin"), {"typeface": "Aptos"})
                _ = latin
                ET.SubElement(run, q(A, "t")).text = line_text
                ET.SubElement(para, q(A, "endParaRPr"), {"lang": "en-US", "sz": str(size * 100)})
        return sid

    def box(self, x, y, w, h, *, fill=WHITE, line=LINE, radius=False):
        return self.shape(x, y, w, h, fill=fill, line=line, radius=radius)

    def text(self, x, y, w, h, value, *, size=15, color=INK, bold=False, align="l", valign="ctr"):
        return self.shape(x, y, w, h, fill=None, line=None, text=value, size=size, color=color,
                          bold=bold, align=align, valign=valign, margin=0.02)

    def card(self, x, y, w, h, heading, body, *, accent=BLUE, body_size=14):
        self.box(x, y, w, h, fill=WHITE, line=LINE, radius=True)
        self.box(x, y, 0.08, h, fill=accent, line=accent, radius=True)
        self.text(x + 0.22, y + 0.18, w - 0.38, 0.4, heading, size=16, color=NAVY, bold=True)
        self.text(x + 0.22, y + 0.68, w - 0.42, h - 0.82, body, size=body_size, color=MUTED, valign="t")

    def finish(self) -> bytes:
        override = ET.SubElement(self.root, q(P, "clrMapOvr"))
        ET.SubElement(override, q(A, "masterClrMapping"))
        return ET.tostring(self.root, encoding="utf-8", xml_declaration=True)


def slide_one():
    s = Slide(1, "One chat core. Two transports.", "Smart Chat Room")
    s.box(0.72, 1.75, 7.2, 4.62, fill=NAVY, line=NAVY, radius=True)
    s.text(1.15, 2.2, 6.2, 0.38, "REAL-TIME MESSAGING", size=13, color="67E8F9", bold=True)
    s.text(1.15, 2.83, 6.1, 1.25, "TCP + WebSocket\nwith persistent chat", size=30, color=WHITE, bold=True)
    s.text(1.18, 4.55, 5.9, 0.85, "Java 21  /  MySQL 8  /  FastAPI\nAuthentication, rooms, history and moderation", size=15, color="D7E5F5")
    for i, (label, accent) in enumerate([("TCP CLI", BLUE), ("WEB UI", CYAN), ("MYSQL", TEAL)]):
        s.box(8.45, 1.95 + i * 1.35, 3.75, 0.9, fill=WHITE, line=LINE, radius=True)
        s.box(8.45, 1.95 + i * 1.35, 0.12, 0.9, fill=accent, line=accent, radius=True)
        s.text(8.84, 2.14 + i * 1.35, 2.9, 0.5, label, size=18, color=NAVY, bold=True)
    s.text(8.55, 6.15, 3.6, 0.35, "Project demo and verification", size=12, color=MUTED)
    return s.finish()


def slide_two():
    s = Slide(2, "Both clients share the same rules", "Architecture")
    s.card(0.8, 2.0, 2.3, 1.35, "Java CLI", "TCP + NDJSON", accent=BLUE)
    s.card(0.8, 4.0, 2.3, 1.35, "Browser", "HTTP + WebSocket", accent=CYAN)
    s.card(4.15, 2.85, 3.1, 1.75, "ChatService", "Auth / membership\nPer-room queue\nBounded workers", accent=TEAL, body_size=13)
    s.card(9.0, 1.85, 3.15, 1.25, "MySQL", "Users, rooms, history", accent=BLUE, body_size=13)
    s.card(9.0, 3.45, 3.15, 1.25, "FastAPI", "Async moderation + LLM adapters", accent=CYAN, body_size=13)
    s.card(9.0, 5.05, 3.15, 1.0, "UDP monitor", "5 s heartbeat / 15 s timeout", accent=GREEN, body_size=12)
    s.text(3.1, 2.18, 1.0, 0.35, "NDJSON", size=11, color=MUTED, bold=True, align="ctr")
    s.text(3.1, 4.18, 1.0, 0.35, "WS", size=11, color=MUTED, bold=True, align="ctr")
    s.text(7.35, 2.1, 1.55, 0.3, "JDBC", size=11, color=MUTED, bold=True, align="ctr")
    s.text(7.35, 3.84, 1.55, 0.3, "HTTP/1.1", size=11, color=MUTED, bold=True, align="ctr")
    s.text(7.35, 5.37, 1.55, 0.3, "Heartbeat", size=11, color=MUTED, bold=True, align="ctr")
    return s.finish()


def slide_three():
    s = Slide(3, "Moderation gates delivery", "Message lifecycle")
    steps = [
        (0.85, "01  AUTH + ROOM", "Check membership before any model call", BLUE),
        (3.95, "02  MODERATE", "Async FastAPI request with timeout", CYAN),
        (7.05, "03  COMMIT", "Store status and score in MySQL", TEAL),
        (10.15, "04  RESPOND", "ACK + broadcast only after commit", GREEN),
    ]
    for x, title, desc, accent in steps:
        s.card(x, 2.0, 2.35, 2.05, title, desc, accent=accent, body_size=13)
    s.card(1.15, 4.65, 4.8, 1.35, "Clean sample", "ACCEPTED / ML  ->  visible to room members", accent=GREEN, body_size=13)
    s.card(7.0, 4.65, 4.8, 1.35, "Toxic sample", "BLOCKED / ML  ->  sender error; omitted from HISTORY", accent=RED, body_size=13)
    s.text(2.95, 2.4, 0.9, 0.25, "->", size=17, color=CYAN, bold=True, align="ctr")
    s.text(6.05, 2.4, 0.9, 0.25, "->", size=17, color=CYAN, bold=True, align="ctr")
    s.text(9.15, 2.4, 0.9, 0.25, "->", size=17, color=CYAN, bold=True, align="ctr")
    return s.finish()


def slide_four():
    s = Slide(4, "Assistant work stays asynchronous", "Assistant features")
    s.card(0.9, 1.95, 3.55, 1.55, "@bot", "Persisted BOT reply; ordinary chat continues while it waits.", accent=BLUE, body_size=13)
    s.card(4.9, 1.95, 3.55, 1.55, "Summary", "Up to 30 visible messages; result goes only to requester.", accent=CYAN, body_size=13)
    s.card(8.9, 1.95, 3.55, 1.55, "Translate", "Select a visible message; original stays unchanged.", accent=TEAL, body_size=13)
    s.box(0.9, 4.0, 11.55, 1.9, fill=NAVY, line=NAVY, radius=True)
    s.text(1.25, 4.25, 4.5, 0.45, "MEASURED MODEL SNAPSHOT", size=12, color="67E8F9", bold=True)
    s.text(1.25, 4.86, 10.5, 0.62, "159,313 English comments  |  F1 0.7688  |  Precision 0.8085  |  Recall 0.7328", size=17, color=WHITE, bold=True)
    s.text(1.28, 5.55, 10.7, 0.25, "Held-out Jigsaw English corpus; this does not establish Vietnamese moderation quality.", size=10, color="D7E5F5")
    return s.finish()


def slide_five():
    s = Slide(5, "Day 6 checks passed on loopback", "Evidence")
    metrics = [("50 / 50", "concurrent PING clients", BLUE), ("55.55 ms", "p95 at 50 clients", CYAN), ("15 s", "heartbeat loss timeout", TEAL)]
    for i, (value, caption, accent) in enumerate(metrics):
        x = 0.85 + i * 4.15
        s.box(x, 2.0, 3.55, 1.55, fill=WHITE, line=LINE, radius=True)
        s.text(x + 0.18, 2.25, 3.2, 0.55, value, size=26, color=accent, bold=True, align="ctr")
        s.text(x + 0.18, 2.95, 3.2, 0.3, caption, size=12, color=MUTED, align="ctr")
    s.card(0.85, 4.15, 5.55, 1.45, "Live stack", "Java + trained FastAPI model + MySQL\nClean accepted; toxic blocked; restart history retained.", accent=GREEN, body_size=12)
    s.card(6.85, 4.15, 5.55, 1.45, "Automated suites", "Java 68/68 tests\nPython API/provider suite 11/11 tests", accent=BLUE, body_size=12)
    s.text(1.0, 6.0, 11.3, 0.42, "PING/PONG only: results do not measure chat, WebSocket, database or AI throughput.", size=11, color=RED, bold=True, align="ctr")
    return s.finish()


def slide_six():
    s = Slide(6, "Known limits and next checks", "Close")
    s.card(0.9, 1.9, 5.35, 1.55, "Verified", "Shared TCP/WebSocket core, MySQL persistence, moderation, reconnect code, bounded queues and UDP timeout.", accent=GREEN, body_size=13)
    s.card(7.05, 1.9, 5.35, 1.55, "Still pending", "Browser visual smoke, MySQL service restart, LAN packet capture and MP4 recording.", accent=RED, body_size=13)
    s.box(0.9, 4.05, 11.5, 1.6, fill=NAVY, line=NAVY, radius=True)
    s.text(1.25, 4.3, 10.7, 0.48, "NEXT: browser reconnect demo  ->  MySQL outage run  ->  LAN capture", size=18, color=WHITE, bold=True, align="ctr")
    s.text(1.25, 5.0, 10.7, 0.35, "The project is ready for a controlled local demo; no v1.0-demo tag until remaining P0 evidence is complete.", size=11, color="D7E5F5", align="ctr")
    return s.finish()


def relationships(items):
    root = ET.Element(q(REL, "Relationships"))
    for rid, target, rel_type in items:
        ET.SubElement(root, q(REL, "Relationship"), {"Id": rid, "Type": rel_type, "Target": target})
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def slide_master() -> bytes:
    root = ET.Element(q(P, "sldMaster"))
    c_sld = ET.SubElement(root, q(P, "cSld"), {"name": "Master"})
    tree = ET.SubElement(c_sld, q(P, "spTree")); group_tree(tree)
    ET.SubElement(root, q(P, "clrMap"), {"bg1": "lt1", "tx1": "dk1", "bg2": "lt2", "tx2": "dk2",
                                          "accent1": "accent1", "accent2": "accent2", "accent3": "accent3",
                                          "accent4": "accent4", "accent5": "accent5", "accent6": "accent6",
                                          "hlink": "hlink", "folHlink": "folHlink"})
    layouts = ET.SubElement(root, q(P, "sldLayoutIdLst"))
    ET.SubElement(layouts, q(P, "sldLayoutId"), {"id": "1", q(R, "id"): "rId1"})
    tx = ET.SubElement(root, q(P, "txStyles"))
    for name in ("titleStyle", "bodyStyle", "otherStyle"):
        style = ET.SubElement(tx, q(P, name)); lvl = ET.SubElement(style, q(A, "lvl1pPr"))
        ET.SubElement(lvl, q(A, "defRPr"), {"sz": "1800"})
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def slide_layout() -> bytes:
    root = ET.Element(q(P, "sldLayout"), {"type": "blank", "preserve": "1"})
    c_sld = ET.SubElement(root, q(P, "cSld"), {"name": "Blank"})
    tree = ET.SubElement(c_sld, q(P, "spTree")); group_tree(tree)
    override = ET.SubElement(root, q(P, "clrMapOvr")); ET.SubElement(override, q(A, "masterClrMapping"))
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def theme() -> bytes:
    root = ET.Element(q(A, "theme"), {"name": "Smart Chat Room"})
    elements = ET.SubElement(root, q(A, "themeElements"))
    colors = ET.SubElement(elements, q(A, "clrScheme"), {"name": "Smart Chat"})
    for tag, color in [("dk1", "000000"), ("lt1", "FFFFFF"), ("dk2", NAVY), ("lt2", PALE),
                       ("accent1", BLUE), ("accent2", CYAN), ("accent3", TEAL), ("accent4", GREEN),
                       ("accent5", RED), ("accent6", MUTED), ("hlink", BLUE), ("folHlink", "7030A0")]:
        node = ET.SubElement(colors, q(A, tag)); ET.SubElement(node, q(A, "srgbClr"), {"val": color})
    fonts = ET.SubElement(elements, q(A, "fontScheme"), {"name": "Aptos"})
    for group in ("majorFont", "minorFont"):
        node = ET.SubElement(fonts, q(A, group)); ET.SubElement(node, q(A, "latin"), {"typeface": "Aptos"})
        ET.SubElement(node, q(A, "ea"), {"typeface": ""}); ET.SubElement(node, q(A, "cs"), {"typeface": ""})
    fmt = ET.SubElement(elements, q(A, "fmtScheme"), {"name": "Simple"})
    fills = ET.SubElement(fmt, q(A, "fillStyleLst"))
    for _ in range(3):
        sf = ET.SubElement(fills, q(A, "solidFill")); ET.SubElement(sf, q(A, "schemeClr"), {"val": "phClr"})
    lines = ET.SubElement(fmt, q(A, "lnStyleLst"))
    for width in (6350, 12700, 19050):
        ln = ET.SubElement(lines, q(A, "ln"), {"w": str(width)}); sf = ET.SubElement(ln, q(A, "solidFill")); ET.SubElement(sf, q(A, "schemeClr"), {"val": "phClr"})
    effects = ET.SubElement(fmt, q(A, "effectStyleLst"))
    for _ in range(3):
        effect = ET.SubElement(effects, q(A, "effectStyle")); ET.SubElement(effect, q(A, "effectLst"))
    bg = ET.SubElement(fmt, q(A, "bgFillStyleLst"))
    for _ in range(3):
        sf = ET.SubElement(bg, q(A, "solidFill")); ET.SubElement(sf, q(A, "schemeClr"), {"val": "phClr"})
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def content_types(slide_count: int) -> bytes:
    root = ET.Element(q(CT, "Types"))
    ET.SubElement(root, q(CT, "Default"), {"Extension": "rels", "ContentType": "application/vnd.openxmlformats-package.relationships+xml"})
    ET.SubElement(root, q(CT, "Default"), {"Extension": "xml", "ContentType": "application/xml"})
    for name, kind in [("ppt/presentation.xml", "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"),
                       ("ppt/slideMasters/slideMaster1.xml", "application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"),
                       ("ppt/slideLayouts/slideLayout1.xml", "application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"),
                       ("ppt/theme/theme1.xml", "application/vnd.openxmlformats-officedocument.theme+xml"),
                       ("docProps/core.xml", "application/vnd.openxmlformats-package.core-properties+xml"),
                       ("docProps/app.xml", "application/vnd.openxmlformats-officedocument.extended-properties+xml")]:
        ET.SubElement(root, q(CT, "Override"), {"PartName": "/" + name, "ContentType": kind})
    for i in range(1, slide_count + 1):
        ET.SubElement(root, q(CT, "Override"), {"PartName": f"/ppt/slides/slide{i}.xml", "ContentType": "application/vnd.openxmlformats-officedocument.presentationml.slide+xml"})
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def presentation(slide_count: int) -> bytes:
    root = ET.Element(q(P, "presentation"))
    masters = ET.SubElement(root, q(P, "sldMasterIdLst")); ET.SubElement(masters, q(P, "sldMasterId"), {"id": "2147483648", q(R, "id"): "rId1"})
    ids = ET.SubElement(root, q(P, "sldIdLst"))
    for i in range(slide_count): ET.SubElement(ids, q(P, "sldId"), {"id": str(256 + i), q(R, "id"): f"rId{i + 2}"})
    ET.SubElement(root, q(P, "sldSz"), {"cx": str(round(WIDTH)), "cy": str(round(HEIGHT)), "type": "wide"})
    ET.SubElement(root, q(P, "notesSz"), {"cx": str(6858000), "cy": str(9144000)})
    style = ET.SubElement(root, q(P, "defaultTextStyle")); lvl = ET.SubElement(style, q(A, "lvl1pPr")); ET.SubElement(lvl, q(A, "defRPr"), {"lang": "en-US"})
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def main() -> None:
    slides = [slide_one(), slide_two(), slide_three(), slide_four(), slide_five(), slide_six()]
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(OUTPUT, "w", ZIP_DEFLATED) as z:
        z.writestr("[Content_Types].xml", content_types(len(slides)))
        z.writestr("_rels/.rels", relationships([("rId1", "ppt/presentation.xml", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument"),
                                                   ("rId2", "docProps/core.xml", "http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties"),
                                                   ("rId3", "docProps/app.xml", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties")]))
        z.writestr("ppt/presentation.xml", presentation(len(slides)))
        rels = [("rId1", "slideMasters/slideMaster1.xml", f"{R}/slideMaster")]
        rels.extend((f"rId{i + 2}", f"slides/slide{i + 1}.xml", f"{R}/slide") for i in range(len(slides)))
        z.writestr("ppt/_rels/presentation.xml.rels", relationships(rels))
        z.writestr("ppt/slideMasters/slideMaster1.xml", slide_master())
        z.writestr("ppt/slideMasters/_rels/slideMaster1.xml.rels", relationships([("rId1", "../slideLayouts/slideLayout1.xml", f"{R}/slideLayout"),
                                                                                 ("rId2", "../theme/theme1.xml", f"{R}/theme")]))
        z.writestr("ppt/slideLayouts/slideLayout1.xml", slide_layout())
        z.writestr("ppt/slideLayouts/_rels/slideLayout1.xml.rels", relationships([("rId1", "../slideMasters/slideMaster1.xml", f"{R}/slideMaster")]))
        z.writestr("ppt/theme/theme1.xml", theme())
        for i, slide in enumerate(slides, start=1):
            z.writestr(f"ppt/slides/slide{i}.xml", slide)
            z.writestr(f"ppt/slides/_rels/slide{i}.xml.rels", relationships([("rId1", "../slideLayouts/slideLayout1.xml", f"{R}/slideLayout")]))
        core = ET.Element("{http://schemas.openxmlformats.org/package/2006/metadata/core-properties}coreProperties")
        ET.SubElement(core, "{http://purl.org/dc/elements/1.1/}title").text = "Smart Chat Room"
        ET.SubElement(core, "{http://purl.org/dc/elements/1.1/}subject").text = "Network Programming project demo"
        z.writestr("docProps/core.xml", ET.tostring(core, encoding="utf-8", xml_declaration=True))
        app = ET.Element("{http://schemas.openxmlformats.org/officeDocument/2006/extended-properties}Properties")
        ET.SubElement(app, "{http://schemas.openxmlformats.org/officeDocument/2006/extended-properties}Application").text = "Smart Chat Room slide generator"
        z.writestr("docProps/app.xml", ET.tostring(app, encoding="utf-8", xml_declaration=True))
    print(f"Wrote {OUTPUT} ({OUTPUT.stat().st_size} bytes, {len(slides)} slides)")


if __name__ == "__main__":
    main()
