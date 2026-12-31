"""Builds docs/AnkiCraft-Player-Guide.pdf, the one-page player setup sheet.

Run with any Python that has reportlab:  python3 scripts/build_player_guide.py
Edit the constants below when prices or the server address change.
"""
from pathlib import Path

from reportlab.lib import colors
from reportlab.lib.enums import TA_CENTER
from reportlab.lib.pagesizes import letter
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.units import inch
from reportlab.platypus import (
    Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle, KeepTogether,
)

SERVER_URL = "http://165.217.128.175:9198"
RELEASES = "github.com/alexdjohnson74/AnkiCraft/releases"
OUT = Path(__file__).resolve().parents[1] / "docs" / "AnkiCraft-Player-Guide.pdf"

GREEN = colors.HexColor("#3F8F3F")
DARK = colors.HexColor("#1F2A1F")
GOLD = colors.HexColor("#C98A1B")
LIGHT = colors.HexColor("#F1F6EE")
MID = colors.HexColor("#DCE8D6")
GREY = colors.HexColor("#5A635A")

base = ParagraphStyle("base", fontName="Helvetica", fontSize=9.6, leading=12.4, textColor=DARK)
title = ParagraphStyle("title", parent=base, fontName="Helvetica-Bold", fontSize=26, leading=30, textColor=colors.white)
tag = ParagraphStyle("tag", parent=base, fontSize=11.5, leading=14, textColor=colors.white)
h = ParagraphStyle("h", parent=base, fontName="Helvetica-Bold", fontSize=12.5, leading=15, textColor=DARK)
step_h = ParagraphStyle("step_h", parent=base, fontName="Helvetica-Bold", fontSize=12, leading=14, textColor=DARK)
where = ParagraphStyle("where", parent=base, fontName="Helvetica-Bold", fontSize=8.5, leading=10, textColor=GREEN)
mono = ParagraphStyle("mono", parent=base, fontName="Courier-Bold", fontSize=9.6, leading=12.4)
small = ParagraphStyle("small", parent=base, fontSize=8.6, leading=11, textColor=GREY)
num = ParagraphStyle("num", parent=base, fontName="Helvetica-Bold", fontSize=22, leading=24, textColor=colors.white, alignment=TA_CENTER)
cell = ParagraphStyle("cell", parent=base, fontSize=9.2, leading=11.5)
cell_b = ParagraphStyle("cell_b", parent=cell, fontName="Helvetica-Bold")


def P(text, style=base):
    return Paragraph(text, style)


def header():
    t = Table(
        [[P("AnkiCraft", title)],
         [P("Study flashcards in Anki. Earn loot on the server. Setup takes about 2 minutes.", tag)]],
        colWidths=[7.3 * inch],
    )
    t.setStyle(TableStyle([
        ("BACKGROUND", (0, 0), (-1, -1), GREEN),
        ("LEFTPADDING", (0, 0), (-1, -1), 14), ("RIGHTPADDING", (0, 0), (-1, -1), 14),
        ("TOPPADDING", (0, 0), (0, 0), 12), ("BOTTOMPADDING", (0, 0), (0, 0), 0),
        ("TOPPADDING", (0, 1), (0, 1), 2), ("BOTTOMPADDING", (0, 1), (0, 1), 12),
    ]))
    return t


def step(n, where_txt, heading, lines):
    badge = Table([[P(str(n), num)]], colWidths=[0.55 * inch], rowHeights=[0.55 * inch])
    badge.setStyle(TableStyle([
        ("BACKGROUND", (0, 0), (-1, -1), GOLD),
        ("VALIGN", (0, 0), (-1, -1), "MIDDLE"),
        ("LEFTPADDING", (0, 0), (-1, -1), 0), ("RIGHTPADDING", (0, 0), (-1, -1), 0),
    ]))
    body = [P(where_txt, where), P(heading, step_h), Spacer(1, 3)] + lines
    t = Table([[badge, body]], colWidths=[0.75 * inch, 6.55 * inch])
    t.setStyle(TableStyle([
        ("BACKGROUND", (0, 0), (-1, -1), LIGHT),
        ("BOX", (0, 0), (-1, -1), 0.75, MID),
        ("VALIGN", (0, 0), (0, 0), "TOP"), ("VALIGN", (1, 0), (1, 0), "TOP"),
        ("LEFTPADDING", (0, 0), (0, 0), 10), ("TOPPADDING", (0, 0), (-1, -1), 9),
        ("BOTTOMPADDING", (0, 0), (-1, -1), 9), ("RIGHTPADDING", (1, 0), (1, 0), 12),
    ]))
    return KeepTogether(t)


def bullet(text):
    return P(f"&bull;&nbsp;&nbsp;{text}", base)


def build():
    doc = SimpleDocTemplate(
        str(OUT), pagesize=letter,
        leftMargin=0.6 * inch, rightMargin=0.6 * inch, topMargin=0.5 * inch, bottomMargin=0.45 * inch,
        title="AnkiCraft Player Guide", author="AnkiCraft",
    )
    s = []
    s.append(header())
    s.append(Spacer(1, 10))

    s.append(step(1, "IN MINECRAFT, ON THE SERVER", "Get your link code", [
        bullet("Type <font name='Courier-Bold'>/ankicraft link</font> in chat."),
        bullet("The server replies with an 8-letter <b>code</b> and the <b>server URL</b>. "
               "Click each one in chat to copy it. The code is yours alone; don't share it."),
    ]))
    s.append(Spacer(1, 7))
    s.append(step(2, "ON YOUR COMPUTER", "Install the Anki add-on", [
        bullet(f"Go to <font name='Courier-Bold'>{RELEASES}</font> and download "
               "<font name='Courier-Bold'>ankicraft.ankiaddon</font>."),
        bullet("Double-click the file. Anki installs it. <b>Restart Anki.</b> (Anki 23.10 or newer.)"),
    ]))
    s.append(Spacer(1, 7))
    s.append(step(3, "IN ANKI", "Link your account", [
        bullet("Click the new <b>AnkiCraft</b> menu at the top of Anki, then <b>Link Minecraft account</b>."),
        bullet(f"<b>Server URL:</b> <font name='Courier-Bold'>{SERVER_URL}</font>"),
        bullet("<b>Minecraft username:</b> exactly as it appears in game. &nbsp;&nbsp;<b>Link code:</b> the code from step 1."),
        bullet("Click <b>Link</b>. You're done. From now on your reviews earn points automatically."),
    ]))
    s.append(Spacer(1, 12))

    # --- How it works + prices side by side
    how = [
        P("How it works", h), Spacer(1, 4),
        bullet("<b>Good = 1 point. Easy = 2 points.</b> Again and Hard earn nothing. No daily limit."),
        bullet("Points are sent automatically a few seconds after you answer. Offline? They're kept and sent later."),
        bullet("<b>AnkiCraft menu &gt; Shop</b> shows your balance. Pick a category, pick an item, click <b>Buy</b>."),
        bullet("Rewards appear in your inventory <b>the next time you log in</b> (instantly if you're online)."),
        bullet("Pets spawn beside you, already tamed and yours. A nautilus waits until you stand in water."),
        Spacer(1, 8),
        P("If something's off", h), Spacer(1, 4),
        bullet("<i>Not linked / bad token:</i> run <font name='Courier-Bold'>/ankicraft link</font> again and enter the new code."),
        bullet("<i>Could not reach server:</i> check the URL is exactly as above and the server is online."),
        bullet("<i>Balance looks stale:</i> points are sent a few seconds after you stop answering. Click <b>Refresh</b> in the Shop."),
        bullet("<i>New computer:</i> install the add-on again and repeat steps 1 and 3."),
    ]
    prices = [
        [P("Reward", cell_b), P("Points", cell_b)],
        [P("Ores (coal, iron, gold, emerald...)", cell), P("5 each", cell)],
        [P("Diamond", cell), P("30 each", cell)],
        [P("Building blocks, per bundle", cell), P("75-150", cell)],
        [P("Rare materials, per bundle", cell), P("100-200", cell)],
        [P("Netherite ingot, Trident", cell), P("250", cell)],
        [P("Cats, parrots, horses, camels...", cell), P("500", cell)],
        [P("Dog (9 biome variants)", cell), P("1,000", cell)],
        [P("Any enchanted book, max level", cell), P("1,000", cell)],
        [P("Mace, Totem of Undying", cell), P("1,000", cell)],
        [P("Max-stat horse", cell), P("2,000", cell)],
        [P("Nautilus / Zombie Nautilus", cell), P("2,000", cell)],
        [P("Armor trim, set of 4", cell), P("2,000", cell)],
        [P("Elytra", cell), P("2,000", cell)],
    ]
    pt = Table(prices, colWidths=[2.05 * inch, 0.75 * inch])
    pt.setStyle(TableStyle([
        ("BACKGROUND", (0, 0), (-1, 0), GREEN), ("TEXTCOLOR", (0, 0), (-1, 0), colors.white),
        ("ROWBACKGROUNDS", (0, 1), (-1, -1), [colors.white, LIGHT]),
        ("BOX", (0, 0), (-1, -1), 0.75, MID), ("LINEBELOW", (0, 0), (-1, -2), 0.4, MID),
        ("TOPPADDING", (0, 0), (-1, -1), 3), ("BOTTOMPADDING", (0, 0), (-1, -1), 3),
        ("LEFTPADDING", (0, 0), (-1, -1), 6), ("RIGHTPADDING", (0, 0), (-1, -1), 6),
        ("ALIGN", (1, 0), (1, -1), "RIGHT"),
    ]))
    for row in prices:
        row[1].style = ParagraphStyle("r", parent=row[1].style, alignment=2)
    right = [P("Prices", h), Spacer(1, 4), pt, Spacer(1, 4),
             P("Prices are set by the server owner and may change. Everything else, you craft yourself.", small)]

    two = Table([[how, right]], colWidths=[4.3 * inch, 3.0 * inch])
    two.setStyle(TableStyle([
        ("VALIGN", (0, 0), (-1, -1), "TOP"),
        ("LEFTPADDING", (0, 0), (0, 0), 0), ("RIGHTPADDING", (0, 0), (0, 0), 14),
        ("LEFTPADDING", (1, 0), (1, 0), 0), ("RIGHTPADDING", (1, 0), (1, 0), 0),
    ]))
    s.append(two)
    s.append(Spacer(1, 10))
    s.append(P(f"Source code, downloads and updates: <font name='Courier-Bold'>{RELEASES}</font> &nbsp;&middot;&nbsp; "
               "Your Anki data never leaves your computer; only counts of Good/Easy answers are sent to the server.", small))

    doc.build(s)
    return OUT


if __name__ == "__main__":
    print("Wrote", build())
