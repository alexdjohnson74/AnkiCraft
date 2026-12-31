"""The Bending tab of the shop.

A player's bending class (air, earth, fire, water, or the one Avatar) is what
they bend on the Minecraft server. The tab has three screens:

1. A short introduction, the first time an account opens the tab.
2. Choosing an element (first time, and from "Change element").
3. The player's own shop: their element's items and scrolls, the things every
   bender can use, and becoming the Avatar at the bottom. The Avatar gets one
   tab per element instead, and a General tab for the rest.

Once a class is chosen the tab always opens on 3.

Everything shown comes from the server's catalog (`bending` in /catalog and
/status); nothing about elements, abilities or prices is written down here.
"""
from __future__ import annotations

from aqt.qt import (
    QAbstractButton,
    QButtonGroup,
    QColor,
    QDialog,
    QFont,
    QFontMetrics,
    QFrame,
    QGridLayout,
    QHBoxLayout,
    QLabel,
    QMessageBox,
    QPainter,
    QPainterPath,
    QPalette,
    QPen,
    QPointF,
    QPushButton,
    QRectF,
    QScrollArea,
    QSize,
    QSizePolicy,
    QSpinBox,
    QStackedWidget,
    QTimer,
    QVBoxLayout,
    QWidget,
    Qt,
)
from aqt.utils import showInfo, showWarning, tooltip

from . import api, state

AVATAR = "avatar"
GENERAL = "general"
INTRO = "bending_intro"  # in state.seen(): this account has read the introduction
PRICE_WIDTH = 66
ROW_HEIGHT = 30
DOT = 9


# ---------------------------------------------------------------------------
# Colour. The screen is drawn in the window's own greys; an element's colour
# only ever appears as a small dot and as the line under its tab, and it is the
# server's colour made quieter, so nothing here glares in either theme.
# ---------------------------------------------------------------------------

def _mix(a: QColor, b: QColor, share: float) -> QColor:
    """`share` of a, the rest b."""
    return QColor(
        round(a.red() * share + b.red() * (1 - share)),
        round(a.green() * share + b.green() * (1 - share)),
        round(a.blue() * share + b.blue() * (1 - share)),
    )


def _luminance(c: QColor) -> float:
    def channel(v: int) -> float:
        x = v / 255
        return x / 12.92 if x <= 0.03928 else ((x + 0.055) / 1.055) ** 2.4

    return 0.2126 * channel(c.red()) + 0.7152 * channel(c.green()) + 0.0722 * channel(c.blue())


def _soft(color: QColor, dark: bool) -> QColor:
    """The same hue with the saturation capped and a middling lightness."""
    h, s, l, _alpha = color.getHslF()
    s = min(s, 0.30)
    l = min(max(l, 0.58), 0.66) if dark else min(max(l, 0.46), 0.56)
    out = QColor()
    out.setHslF(max(h, 0.0), s, l)  # h is -1 for a grey such as Air's
    return out


def _points(n: int) -> str:
    return f"{n:,}"


def _a(word: str) -> str:
    return ("an " if word[:1].lower() in "aeiou" else "a ") + word


class _Look:
    """Greys taken from the window's palette once per render."""

    def __init__(self, widget: QWidget):
        pal = widget.palette()
        self.window = pal.color(QPalette.ColorRole.Window)
        self.text = pal.color(QPalette.ColorRole.WindowText)
        self.dark = _luminance(self.window) < 0.2
        self.muted = _mix(self.text, self.window, 0.60)   # secondary text
        self.dim = _mix(self.text, self.window, 0.42)     # what cannot be used right now
        self.line = _mix(self.text, self.window, 0.10)    # hairlines
        self.edge = _mix(self.text, self.window, 0.38)    # outline of the chosen thing
        self.wash = _mix(self.text, self.window, 0.05)    # something clickable, at rest
        self.wash_hover = _mix(self.text, self.window, 0.10)
        self.wash_down = _mix(self.text, self.window, 0.15)

    def soft(self, color: QColor) -> QColor:
        return _soft(color, self.dark)


def _dot(p: QPainter, rect: QRectF, colors: list[QColor]) -> None:
    """A filled circle; with several colours, equal slices of each (the Avatar)."""
    p.save()
    p.setPen(Qt.PenStyle.NoPen)
    if len(colors) == 1:
        p.setBrush(colors[0])
        p.drawEllipse(rect)
    elif colors:
        span = 360 * 16 // len(colors)
        for i, c in enumerate(colors):
            p.setBrush(c)
            p.drawPie(rect, 90 * 16 - i * span, -span)
    p.restore()


def _weighted(font: QFont, strong: bool) -> QFont:
    f = QFont(font)
    f.setWeight(QFont.Weight.DemiBold if strong else QFont.Weight.Normal)
    return f


def _press_on_enter(button: QAbstractButton, event) -> None:
    """Return and Enter press a drawn button, as Space does (and the window does not see them)."""
    if event.key() in (Qt.Key.Key_Return, Qt.Key.Key_Enter) and button.isEnabled():
        event.accept()
        button.click()
        return
    QAbstractButton.keyPressEvent(button, event)


# ---------------------------------------------------------------------------
# Quiet link: a small drawn arrow glyph and a few words ("Change element")
# ---------------------------------------------------------------------------

class _Link(QAbstractButton):
    SWAP = "swap"  # two arrows, one each way
    BACK = "back"  # one arrow, pointing left
    GLYPH = 12

    def __init__(self, text: str, glyph: str, parent: QWidget | None = None):
        super().__init__(parent)
        self._glyph = glyph
        self._look: _Look | None = None
        self.setText(text)
        self.setAttribute(Qt.WidgetAttribute.WA_Hover, True)
        self.setCursor(Qt.CursorShape.PointingHandCursor)
        self.setFocusPolicy(Qt.FocusPolicy.TabFocus)
        self.setAccessibleName(text)

    def set_look(self, look: _Look) -> None:
        self._look = look
        self.update()

    def sizeHint(self) -> QSize:
        return QSize(8 + self.GLYPH + 7 + QFontMetrics(self.font()).horizontalAdvance(self.text()) + 10, 28)

    def minimumSizeHint(self) -> QSize:
        return self.sizeHint()

    def keyPressEvent(self, event) -> None:
        _press_on_enter(self, event)

    def paintEvent(self, _event) -> None:
        look = self._look
        if look is None:
            return
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        box = QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5)
        shape = QPainterPath()
        shape.addRoundedRect(box, 6, 6)
        active = self.underMouse() or self.hasFocus()
        if self.isDown():
            p.fillPath(shape, look.wash_down)
        elif self.underMouse():
            p.fillPath(shape, look.wash_hover)
        if self.hasFocus():
            p.setPen(QPen(look.edge, 1))
            p.drawPath(shape)
        ink = look.text if active else look.muted

        # The glyph, in the text's ink.
        g, x0 = self.GLYPH, 8.0
        y0 = box.center().y() - g / 2
        pen = QPen(ink, 1.3)
        pen.setCapStyle(Qt.PenCapStyle.RoundCap)
        pen.setJoinStyle(Qt.PenJoinStyle.RoundJoin)
        p.setPen(pen)
        head = 3.0
        arrows = ([(y0 + g * 0.3, 1), (y0 + g * 0.72, -1)] if self._glyph == self.SWAP
                  else [(y0 + g / 2, -1)])
        for y, way in arrows:
            left, right = x0 + 0.5, x0 + g - 0.5
            p.drawLine(QPointF(left, y), QPointF(right, y))
            tip = right if way > 0 else left
            path = QPainterPath()
            path.moveTo(tip - way * head, y - head)
            path.lineTo(tip, y)
            path.lineTo(tip - way * head, y + head)
            p.drawPath(path)

        p.setPen(ink)
        p.setFont(self.font())
        x = x0 + g + 7
        p.drawText(QRectF(x, box.top(), box.right() - x, box.height()),
                   Qt.AlignmentFlag.AlignVCenter | Qt.AlignmentFlag.AlignLeft, self.text())
        p.end()


# ---------------------------------------------------------------------------
# Class chip
# ---------------------------------------------------------------------------

class _ClassChip(QAbstractButton):
    """One bending class to pick: a dot in its colour, its name, and a short note."""

    def __init__(self, class_id: str, parent: QWidget | None = None, height: int = 34):
        super().__init__(parent)
        self.class_id = class_id
        self._name = ""
        self._note = ""
        self._colors: list[QColor] = []
        self._look: _Look | None = None
        self._height = height
        self.setCheckable(True)
        self.setAttribute(Qt.WidgetAttribute.WA_Hover, True)
        self.setFocusPolicy(Qt.FocusPolicy.TabFocus)
        self.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Fixed)

    def nextCheckState(self) -> None:
        """A click asks to change class; the tick only moves once the server agrees."""

    def show_as(self, look: _Look, name: str, note: str, colors: list[QColor], current: bool,
                enabled: bool, tip: str) -> None:
        self._look = look
        self._name = name
        self._note = note
        self._colors = colors
        self.setChecked(current)
        self.setEnabled(enabled)
        self.setToolTip(tip)
        self.setAccessibleName(f"{name}, your class" if current else f"{name} {note}".strip())
        self.setCursor(Qt.CursorShape.PointingHandCursor if enabled and not current else Qt.CursorShape.ArrowCursor)
        self.updateGeometry()
        self.update()

    def _content_width(self) -> int:
        width = DOT + 7 + QFontMetrics(_weighted(self.font(), True)).horizontalAdvance(self._name)
        if self._note:
            width += 8 + QFontMetrics(self.font()).horizontalAdvance(self._note)
        return width

    def sizeHint(self) -> QSize:
        return QSize(self._content_width() + 26, self._height)

    def minimumSizeHint(self) -> QSize:
        return QSize(self._content_width() + 14, self._height)

    def keyPressEvent(self, event) -> None:
        _press_on_enter(self, event)

    def paintEvent(self, _event) -> None:
        look = self._look
        if look is None:
            return
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        on, live = self.isChecked(), self.isEnabled()
        box = QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5)
        shape = QPainterPath()
        shape.addRoundedRect(box, 7, 7)
        if on:
            p.fillPath(shape, look.wash_down)
        elif live and self.underMouse():
            p.fillPath(shape, look.wash_hover)
        p.setPen(QPen(look.edge if on or self.hasFocus() else look.line, 1))
        p.drawPath(shape)

        name_font = _weighted(self.font(), on)
        name_width = QFontMetrics(name_font).horizontalAdvance(self._name)
        x = box.center().x() - self._content_width() / 2
        if not live:
            p.setOpacity(0.55)
        _dot(p, QRectF(x, box.center().y() - DOT / 2, DOT, DOT), self._colors)
        x += DOT + 7
        flags = Qt.AlignmentFlag.AlignVCenter | Qt.AlignmentFlag.AlignLeft
        p.setFont(name_font)
        p.setPen(look.text if live else look.muted)
        p.drawText(QRectF(x, box.top(), name_width + 4, box.height()), flags, self._name)
        if self._note:
            x += name_width + 8
            p.setFont(self.font())
            p.setPen(look.muted)
            p.drawText(QRectF(x, box.top(), box.right() - x, box.height()), flags, self._note)
        p.end()


# ---------------------------------------------------------------------------
# Element tab
# ---------------------------------------------------------------------------

class _Tab(QAbstractButton):
    """A word, a dot in the element's colour, and a line under it when it is the open tab."""

    def __init__(self, text: str, color: QColor | None, look: _Look, usable: bool, parent: QWidget | None = None):
        super().__init__(parent)
        self._color = color
        self._look = look
        self._usable = usable
        self.setText(text)
        self.setCheckable(True)
        self.setAttribute(Qt.WidgetAttribute.WA_Hover, True)
        self.setCursor(Qt.CursorShape.PointingHandCursor)
        self.setFocusPolicy(Qt.FocusPolicy.TabFocus)

    def _lead(self) -> int:
        return DOT + 6 if self._color is not None else 0

    def sizeHint(self) -> QSize:
        # Measured in the heavier weight so the row does not shift when a tab opens.
        return QSize(self._lead() + QFontMetrics(_weighted(self.font(), True)).horizontalAdvance(self.text()) + 4, 32)

    def paintEvent(self, _event) -> None:
        look = self._look
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        on = self.isChecked()
        if on or self.underMouse() or self.hasFocus():
            ink = look.text
        else:
            ink = look.muted if self._usable else look.dim
        h = self.height()
        if self._color is not None:
            if not (on or self._usable):
                p.setOpacity(0.6)
            _dot(p, QRectF(1, (h - 3 - DOT) / 2, DOT, DOT), [self._color])
            p.setOpacity(1.0)
        p.setFont(_weighted(self.font(), on))
        p.setPen(ink)
        p.drawText(QRectF(self._lead(), 0, self.width() - self._lead(), h - 3),
                   Qt.AlignmentFlag.AlignVCenter | Qt.AlignmentFlag.AlignLeft, self.text())
        if on:
            p.fillRect(QRectF(0, h - 2, self.width(), 2), self._color if self._color is not None else look.muted)
        p.end()


# ---------------------------------------------------------------------------
# Purchase confirmation, with a quantity
# ---------------------------------------------------------------------------

class _ConfirmPurchase(QDialog):
    def __init__(self, parent: QWidget, label: str, cost: int, most: int, balance: int, warning: str | None):
        super().__init__(parent)
        self.cost = cost
        self.balance = balance
        self.setWindowTitle("Confirm purchase")
        self.setMinimumWidth(380)
        root = QVBoxLayout(self)

        name = QLabel(label)
        name.setTextFormat(Qt.TextFormat.PlainText)
        f = _weighted(name.font(), True)
        f.setPointSize(f.pointSize() + 1)
        name.setFont(f)
        root.addWidget(name)

        if warning:
            warn = QLabel(warning)
            warn.setTextFormat(Qt.TextFormat.PlainText)
            warn.setWordWrap(True)
            look = _Look(parent)
            warn.setStyleSheet(
                f"QLabel {{ color: {look.text.name()}; background: {look.wash.name()}; "
                f"border-left: 2px solid {look.edge.name()}; padding: 6px 8px; }}"
            )
            root.addWidget(warn)

        self.qty = QSpinBox()
        self.qty.setRange(1, max(1, min(most, balance // cost if cost else most)))
        self.qty.valueChanged.connect(self._update)
        if self.qty.maximum() > 1:
            row = QHBoxLayout()
            row.addWidget(QLabel("How many"))
            row.addWidget(self.qty)
            row.addStretch()
            root.addLayout(row)

        self.total = QLabel()
        root.addWidget(self.total)
        note = QLabel("Delivered the next time you log in, or right away if you are online.")
        note.setWordWrap(True)
        note.setStyleSheet(f"color: {_Look(parent).muted.name()};")
        root.addWidget(note)

        buttons = QHBoxLayout()
        buttons.addStretch()
        cancel = QPushButton("Cancel")
        cancel.clicked.connect(self.reject)
        self.buy = QPushButton("Buy")
        self.buy.setDefault(True)
        self.buy.clicked.connect(self.accept)
        buttons.addWidget(cancel)
        buttons.addWidget(self.buy)
        root.addLayout(buttons)
        self._update()

    def amount(self) -> int:
        return self.qty.value()

    def _update(self) -> None:
        total = self.cost * self.qty.value()
        self.total.setText(f"Total: {_points(total)} points. You will have {_points(self.balance - total)} left.")
        self.buy.setText(f"Buy for {_points(total)}")


# ---------------------------------------------------------------------------
# The panel
# ---------------------------------------------------------------------------

MESSAGE, INTRO_PAGE, CHOOSE_PAGE, SHOP_PAGE = range(4)


class BendingPanel(QWidget):
    """
    `on_account(reply)` is called with the server's reply after a purchase or a
    class change (it carries the new balance); `on_reload()` asks the shop to
    fetch everything again.
    """

    def __init__(self, mw, on_account, on_reload, parent: QWidget | None = None):
        super().__init__(parent)
        self.mw = mw
        self.on_account = on_account
        self.on_reload = on_reload
        self.cat: dict = {}
        self.me: dict = {}
        self.balance = 0
        self._tab: str | None = None  # the element tab the Avatar is on
        self._choosing = False         # "Change element" was pressed
        self._account = ""             # whose data is shown
        self._look: _Look | None = None
        self._chips: dict[str, _ClassChip] = {}
        self._build()

    # ---- layout --------------------------------------------------------------
    def _build(self) -> None:
        root = QVBoxLayout(self)
        root.setContentsMargins(4, 0, 0, 0)
        root.setSpacing(0)
        self.body = QStackedWidget()
        root.addWidget(self.body, 1)

        # A message: bending is not available here.
        self.message = QLabel()
        self.message.setWordWrap(True)
        self.message.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.message.setTextFormat(Qt.TextFormat.PlainText)
        self.body.addWidget(self.message)

        # The introduction, once per account.
        intro = QWidget()
        ib = QVBoxLayout(intro)
        ib.setContentsMargins(0, 10, 14, 10)
        ib.setSpacing(0)
        ib.addWidget(self._title("Bending"))
        ib.addSpacing(12)
        self.intro_lines: list[QLabel] = []
        for _ in range(3):
            line = self._text()
            line.setMaximumWidth(500)
            ib.addWidget(line)
            ib.addSpacing(8)
            self.intro_lines.append(line)
        ib.addSpacing(10)
        go_row = QHBoxLayout()
        self.intro_go = QPushButton("Continue")
        self.intro_go.setAutoDefault(True)
        self.intro_go.clicked.connect(self._intro_done)
        go_row.addWidget(self.intro_go)
        go_row.addStretch()
        ib.addLayout(go_row)
        ib.addStretch()
        self.body.addWidget(intro)

        # Choosing an element.
        choose = QWidget()
        cb = QVBoxLayout(choose)
        cb.setContentsMargins(0, 10, 14, 0)
        cb.setSpacing(0)
        cb.addWidget(self._title("Choose your element"))
        cb.addSpacing(8)
        self.choose_hint = self._text()
        cb.addWidget(self.choose_hint)
        cb.addSpacing(16)
        self.chips_row = QHBoxLayout()
        self.chips_row.setSpacing(8)
        cb.addLayout(self.chips_row)
        cb.addSpacing(12)
        self.choose_note = self._text()
        cb.addWidget(self.choose_note)
        for label in (self.choose_hint, self.choose_note):
            label.setMaximumWidth(560)
        cb.addStretch()
        self.choose_rule = self._hairline()
        cb.addWidget(self.choose_rule)
        back_row = QHBoxLayout()
        back_row.setContentsMargins(0, 6, 0, 6)
        self.back = _Link("Back to your scrolls", _Link.BACK)
        self.back.clicked.connect(self._stop_choosing)
        back_row.addWidget(self.back)
        back_row.addStretch()
        cb.addLayout(back_row)
        self.body.addWidget(choose)

        # The player's shop.
        shop = QWidget()
        sb = QVBoxLayout(shop)
        sb.setContentsMargins(0, 0, 0, 0)
        sb.setSpacing(0)
        self.shop_note = self._text()
        self.shop_note.setContentsMargins(0, 0, 14, 8)
        sb.addWidget(self.shop_note)
        self.tabs_row = QHBoxLayout()
        self.tabs_row.setSpacing(22)
        self.tabs_row.setContentsMargins(0, 0, 0, 0)
        sb.addLayout(self.tabs_row)
        self.tab_rule = self._hairline()
        sb.addWidget(self.tab_rule)
        self.pages = QStackedWidget()
        sb.addWidget(self.pages, 1)
        self.shop_rule = self._hairline()
        sb.addWidget(self.shop_rule)
        change_row = QHBoxLayout()
        change_row.setContentsMargins(0, 6, 0, 6)
        self.change = _Link("Change element", _Link.SWAP)
        self.change.clicked.connect(self._start_choosing)
        change_row.addWidget(self.change)
        change_row.addStretch()
        sb.addLayout(change_row)
        self.body.addWidget(shop)

        self.tab_group = QButtonGroup(self)
        self.tab_group.setExclusive(True)

    def _title(self, text: str) -> QLabel:
        label = QLabel(text)
        label.setTextFormat(Qt.TextFormat.PlainText)
        f = _weighted(label.font(), True)
        f.setPointSize(f.pointSize() + 2)
        label.setFont(f)
        return label

    def _text(self) -> QLabel:
        label = QLabel()
        label.setWordWrap(True)
        label.setTextFormat(Qt.TextFormat.PlainText)
        return label

    def _hairline(self) -> QFrame:
        line = QFrame()
        line.setFixedHeight(1)
        return line

    # ---- data ------------------------------------------------------------------
    def set_data(self, catalog: dict | None, status: dict | None, balance: int) -> None:
        self.cat = catalog or {}
        self.me = status or {}
        self.balance = int(balance)
        account = api.username().lower()
        if account != self._account:
            self._account = account
            self._choosing = False
            self._tab = None
        self._render()

    def set_balance(self, balance: int) -> None:
        if int(balance) != self.balance:
            self.balance = int(balance)
            self._render()

    def _elements(self) -> dict[str, dict]:
        return {e["id"]: e for e in self.cat.get("elements", [])}

    def _color(self, element_id: str | None) -> QColor | None:
        """The element's colour, quietened; None for what has no element."""
        e = self._elements().get(element_id or "")
        c = QColor(e.get("color", "")) if e else QColor()
        return (self._look or _Look(self)).soft(c) if c.isValid() else None

    def _class_name(self, class_id: str | None) -> str:
        for c in self.cat.get("classes", []):
            if c["id"] == class_id:
                return c.get("name", class_id)
        return class_id or ""

    def _element_word(self, element_id: str | None) -> str:
        """"fire", for use inside a sentence."""
        return self._elements().get(element_id or "", {}).get("name", element_id or "").lower()

    def _avatar(self) -> dict | None:
        return next((c for c in self.cat.get("classes", []) if c.get("id") == AVATAR), None)

    def _change_cost(self) -> int:
        """What changing element costs this player now (their first pick is free)."""
        if self.me.get("class"):
            return int(self.me.get("element_cost", self.cat.get("class_change_cost", 0)) or 0)
        return int(self.cat.get("class_change_cost", 0) or 0)

    def _can_use(self, element_id: str | None) -> bool:
        mine = self.me.get("class")
        return element_id is None or mine == AVATAR or mine == element_id

    # ---- what was seen ---------------------------------------------------------
    def _seen_intro(self) -> bool:
        if not self._account:
            return False
        try:
            return state.seen(INTRO, self._account)
        except Exception:
            return False

    def _mark_intro_seen(self) -> None:
        if self._account and not self._seen_intro():
            try:
                state.mark_seen(INTRO, self._account)
            except OSError:
                pass  # shown again next time; nothing else depends on it

    # ---- rendering -------------------------------------------------------------
    def _render(self) -> None:
        look = self._look = _Look(self)
        for label in (self.message, self.choose_hint, self.choose_note, self.shop_note):
            label.setStyleSheet(f"color: {look.muted.name()};")
        for rule in (self.tab_rule, self.shop_rule, self.choose_rule):
            rule.setStyleSheet(f"background: {look.line.name()};")
        self.back.set_look(look)
        self.change.set_look(look)

        if not self.cat.get("available"):
            self.message.setText(self.cat.get("reason") or "Bending is not available on this server.")
            self.body.setCurrentIndex(MESSAGE)
            return
        mine = self.me.get("class")
        if mine:
            # Someone who already bends has no need for the introduction.
            self._mark_intro_seen()
        if not mine and not self._seen_intro():
            self._render_intro()
            self.body.setCurrentIndex(INTRO_PAGE)
        elif not mine or self._choosing:
            self._render_choose(look)
            self.body.setCurrentIndex(CHOOSE_PAGE)
        else:
            self._render_shop(look)
            self.body.setCurrentIndex(SHOP_PAGE)

    def _render_intro(self) -> None:
        change = int(self.cat.get("class_change_cost", 0) or 0)
        avatar = self._avatar()
        self.intro_lines[0].setText("Pick an element, then spend your points on its scrolls. "
                                    "Each scroll is an ability you can use in Minecraft.")
        if change > 0:
            self.intro_lines[1].setText("You bend one element at a time. Your first pick is free, "
                                        f"and changing it later costs {_points(change)} points.")
        else:
            self.intro_lines[1].setText("You bend one element at a time, "
                                        "and you can change it whenever you like for free.")
        if avatar is not None:
            cost = int(avatar.get("cost", 0) or 0)
            price = f"for {_points(cost)} points " if cost > 0 else ""
            self.intro_lines[2].setText(f"Or you can become the Avatar {price}and bend all four. "
                                        "There is only one Avatar on the server.")
            self.intro_lines[2].show()
        else:
            self.intro_lines[2].hide()

    def _render_choose(self, look: _Look) -> None:
        elements = self.cat.get("elements", [])
        mine = self.me.get("class")
        cost = self._change_cost()
        wanted = [e["id"] for e in elements]
        if list(self._chips) != wanted:
            while self.chips_row.count():
                w = self.chips_row.takeAt(0).widget()
                if w:
                    w.deleteLater()
            self._chips = {}
            for eid in wanted:
                chip = _ClassChip(eid, height=40)
                chip.setSizePolicy(QSizePolicy.Policy.Preferred, QSizePolicy.Policy.Fixed)
                chip.setMinimumWidth(110)
                chip.clicked.connect(lambda _=False, c=eid: self._choose(c))
                self.chips_row.addWidget(chip)
                self._chips[eid] = chip
            self.chips_row.addStretch()
            if self._chips:
                # Made after the footer: put the footer back after them for Tab.
                QWidget.setTabOrder(list(self._chips.values())[-1], self.back)

        for e in elements:
            eid = e["id"]
            current = eid == mine
            name = e.get("name", eid)
            note = _points(cost) if mine and not current and cost > 0 else ""
            if current:
                tip = f"You bend {name.lower()} now."
            elif note:
                tip = f"Bend {name.lower()} on the server, for {note} points."
            else:
                tip = f"Bend {name.lower()} on the server."
            color = self._color(eid)
            self._chips[eid].show_as(look, name, note, [color] if color else [], current, True, tip)

        if not mine:
            hint = ("You bend one element at a time. Your first pick is free, and changing it later costs "
                    f"{_points(cost)} points." if cost > 0 else
                    "You bend one element at a time. You can change it later for free.")
            note = ""
        elif mine == AVATAR:
            hint = "You are the Avatar now."
            note = ("Picking a single element ends your time as the Avatar, and someone else can claim it. "
                    "The points you paid for it are not returned.")
        else:
            hint = f"You bend {self._element_word(mine)} now. " + (
                f"Changing element costs {_points(cost)} points." if cost > 0 else "Changing element is free.")
            note = "The scrolls you already have stay yours, but only your element's scrolls work for you."
        self.choose_hint.setText(hint)
        self.choose_note.setText(note)
        self.choose_note.setVisible(bool(note))
        has_class = bool(mine)
        self.choose_rule.setVisible(has_class)
        self.back.setVisible(has_class)
        if has_class:
            self.back.setText(f"Back to {self._element_word(mine)} scrolls" if mine != AVATAR
                              else "Back to your scrolls")
            self.back.setAccessibleName(self.back.text())
            self.back.updateGeometry()

    def _render_shop(self, look: _Look) -> None:
        mine = self.me.get("class")
        if self.me.get("pending") and mine != AVATAR:
            self.shop_note.setText(f"You start bending {self._element_word(mine)} the next time you join the server.")
            self.shop_note.show()
        else:
            self.shop_note.hide()
        cost = self._change_cost()
        self.change.setToolTip("Changing element is free." if cost <= 0
                               else f"Changing element costs {_points(cost)} points.")
        self._render_tabs(look)

    def _tab_ids(self) -> list[str]:
        mine = self.me.get("class")
        elements = [e["id"] for e in self.cat.get("elements", [])]
        if mine != AVATAR:
            # One element, with what every bender can use on the same page.
            return [mine] if mine in elements else elements[:1]
        ids = list(elements)
        if any(not i.get("element") for i in self.cat.get("items", [])):
            ids.append(GENERAL)
        return ids

    def _render_tabs(self, look: _Look) -> None:
        ids = self._tab_ids()
        mine = self.me.get("class")
        if self._tab not in ids:
            self._tab = mine if mine in ids else (ids[0] if ids else None)
        scroll_at = {}
        for i in range(self.pages.count()):
            page = self.pages.widget(i)
            if isinstance(page, QScrollArea):
                scroll_at[page.property("tab")] = page.verticalScrollBar().value()

        # Start over: the catalog, the class or the balance changed.
        for b in self.tab_group.buttons():
            self.tab_group.removeButton(b)
        while self.tabs_row.count():
            w = self.tabs_row.takeAt(0).widget()
            if w:
                w.deleteLater()
        while self.pages.count():
            w = self.pages.widget(0)
            self.pages.removeWidget(w)
            w.deleteLater()

        elements = self._elements()
        single = len(ids) == 1
        for tab in ids:
            name = "General" if tab == GENERAL else elements[tab].get("name", tab)
            button = _Tab(name, self._color(tab), look, True)
            if single:
                # Only the one: it is a heading, not something to press.
                button.setFocusPolicy(Qt.FocusPolicy.NoFocus)
                button.setCursor(Qt.CursorShape.ArrowCursor)
            button.setProperty("tab", tab)
            button.clicked.connect(lambda _=False, t=tab: self._show_tab(t))
            self.tab_group.addButton(button)
            self.tabs_row.addWidget(button)
            if tab == GENERAL:
                page = self._general_page(look)
            else:
                page = self._element_page(look, tab, with_general=mine != AVATAR)
            page.setProperty("tab", tab)
            self.pages.addWidget(page)
            if scroll_at.get(tab):
                # Not until the page has been laid out and knows how far it scrolls.
                QTimer.singleShot(0, lambda bar=page.verticalScrollBar(), y=scroll_at[tab]: bar.setValue(y))
        self.tabs_row.addStretch()
        self._show_tab(self._tab)
        # The pages are made after the footer: Tab reaches "Change element" after them.
        if self.pages.count():
            last = self.pages.widget(self.pages.count() - 1).findChildren(QAbstractButton)
            if last:
                QWidget.setTabOrder(last[-1], self.change)

    def _show_tab(self, tab: str | None) -> None:
        self._tab = tab
        for i, button in enumerate(self.tab_group.buttons()):
            on = button.property("tab") == tab
            button.setChecked(on)
            if on:
                self.pages.setCurrentIndex(i)

    # ---- pages -----------------------------------------------------------------
    def _page(self) -> tuple[QScrollArea, QVBoxLayout]:
        area = QScrollArea()
        area.setWidgetResizable(True)
        area.setFrameShape(QFrame.Shape.NoFrame)
        area.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        inner = QWidget()
        box = QVBoxLayout(inner)
        box.setContentsMargins(0, 12, 14, 14)
        box.setSpacing(10)
        area.setWidget(inner)
        return area, box

    def _grid(self, price_columns: int) -> QGridLayout:
        grid = QGridLayout()
        grid.setHorizontalSpacing(6)
        grid.setVerticalSpacing(0)
        grid.setColumnStretch(0, 1)
        for col in range(1, price_columns + 1):
            grid.setColumnMinimumWidth(col, PRICE_WIDTH)
        return grid

    def _caption(self, look: _Look, text: str, centered: bool = False) -> QLabel:
        """A small grey word over a group of rows or a column of prices."""
        label = QLabel(text)
        label.setTextFormat(Qt.TextFormat.PlainText)
        f = label.font()
        f.setPointSize(max(9, f.pointSize() - 1))
        label.setFont(f)
        label.setStyleSheet(f"color: {look.muted.name()}; padding-bottom: 5px;")
        if centered:
            label.setAlignment(Qt.AlignmentFlag.AlignHCenter | Qt.AlignmentFlag.AlignBottom)
        return label

    def _gap(self, grid: QGridLayout, row: int) -> int:
        grid.setRowMinimumHeight(row, 16)
        return row + 1

    def _element_page(self, look: _Look, element_id: str, with_general: bool) -> QScrollArea:
        area, box = self._page()
        name = self._elements()[element_id].get("name", element_id)
        usable = self._can_use(element_id)
        tiers = self.cat.get("tiers", [])
        columns = max(1, len(tiers))
        grid = self._grid(columns)
        row = 0
        items = [i for i in self.cat.get("items", []) if i.get("element") == element_id]
        if items:
            grid.addWidget(self._caption(look, "Items"), row, 0)
            row = self._item_rows(grid, row + 1, look, items, columns, name, usable)
            row = self._gap(grid, row)

        abilities = [a for a in self.cat.get("abilities", []) if a.get("element") == element_id]
        if abilities:
            grid.addWidget(self._caption(look, "Scrolls"), row, 0)
            for col, tier in enumerate(tiers, start=1):
                grid.addWidget(self._caption(look, tier.get("name", tier["id"]), centered=True), row, col)
            row += 1
            for a in abilities:
                grid.addWidget(self._rule(look), row, 0, 1, columns + 1)
                row += 1
                grid.addWidget(self._name_cell(a.get("name", a["id"])), row, 0)
                for col, tier in enumerate(tiers, start=1):
                    offer = a.get("tiers", {}).get(tier["id"])
                    if not offer:
                        continue  # this scroll does not come in that level: the gap says so
                    label = f"{a.get('name', a['id'])} Scroll ({tier.get('name', tier['id'])})"
                    cell = self._price_button(look, int(offer["cost"]),
                                              lambda _=False, o=offer, l=label, m=int(a.get("max", 1)), u=usable, n=name:
                                              self._buy(o["id"], l, int(o["cost"]), m, u, n))
                    cell.setAccessibleName(f"{label}, {_points(int(offer['cost']))} points")
                    grid.addWidget(cell, row, col, Qt.AlignmentFlag.AlignVCenter)
                row += 1
            row = self._gap(grid, row)

        general = [i for i in self.cat.get("items", []) if not i.get("element")] if with_general else []
        if general:
            grid.addWidget(self._caption(look, "For every bender"), row, 0)
            row = self._item_rows(grid, row + 1, look, general, columns, None, True)
            row = self._gap(grid, row)

        self._avatar_rows(grid, row, look, columns)
        box.addLayout(grid)
        box.addStretch()
        return area

    def _general_page(self, look: _Look) -> QScrollArea:
        area, box = self._page()
        items = [i for i in self.cat.get("items", []) if not i.get("element")]
        grid = self._grid(1)
        grid.addWidget(self._caption(look, "For every bender"), 0, 0)
        self._item_rows(grid, 1, look, items, 1, None, True)
        box.addLayout(grid)
        box.addStretch()
        return area

    def _avatar_rows(self, grid: QGridLayout, row: int, look: _Look, price_column: int) -> int:
        """Becoming the Avatar, at the bottom of an element's page; for the Avatar, a line saying so."""
        avatar = self._avatar()
        if avatar is None:
            return row
        span = price_column + 1
        if self.me.get("class") == AVATAR:
            grid.addWidget(self._rule(look), row, 0, 1, span)
            line = QLabel("You are the Avatar. Every element's scrolls work for you.")
            line.setTextFormat(Qt.TextFormat.PlainText)
            line.setWordWrap(True)
            line.setMinimumHeight(ROW_HEIGHT)
            line.setStyleSheet(f"color: {look.muted.name()};")
            grid.addWidget(line, row + 1, 0, 1, span)
            return row + 2

        cost = int(avatar.get("cost", 0) or 0)
        owner = str(avatar.get("owner") or "")
        grid.addWidget(self._caption(look, "All four elements"), row, 0)
        grid.addWidget(self._rule(look), row + 1, 0, 1, span)
        row += 2
        if owner:
            note = f"{owner} is the Avatar."
        elif cost > self.balance:
            note = f"You need {_points(cost - self.balance)} more points."
        else:
            note = "There is only one Avatar on the server."
        cell = QWidget()
        line = QHBoxLayout(cell)
        line.setContentsMargins(0, 0, 0, 0)
        line.setSpacing(10)
        title = QLabel("Become the Avatar")
        title.setTextFormat(Qt.TextFormat.PlainText)
        line.addWidget(title)
        aside = QLabel(note)
        aside.setTextFormat(Qt.TextFormat.PlainText)
        aside.setWordWrap(True)
        aside.setStyleSheet(f"color: {look.muted.name()};")
        aside.setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Preferred)
        line.addWidget(aside, 1)
        cell.setMinimumHeight(ROW_HEIGHT)
        grid.addWidget(cell, row, 0)
        if owner:
            taken = QLabel("Taken")
            taken.setAlignment(Qt.AlignmentFlag.AlignCenter)
            taken.setStyleSheet(f"color: {look.dim.name()};")
            taken.setToolTip(f"There is only one Avatar, and it is {owner}.")
            taken.setAccessibleName(f"Become the Avatar: taken, {owner} is the Avatar")
            grid.addWidget(taken, row, price_column, Qt.AlignmentFlag.AlignVCenter)
        else:
            button = self._price_button(look, cost, lambda _=False: self._choose(AVATAR))
            button.setAccessibleName(f"Become the Avatar, {_points(cost)} points")
            if button.isEnabled():
                button.setToolTip(f"Bend all four elements for {_points(cost)} points.")
            grid.addWidget(button, row, price_column, Qt.AlignmentFlag.AlignVCenter)
        return row + 1

    def _item_rows(self, grid: QGridLayout, row: int, look: _Look, items: list[dict], price_column: int,
                   element_name: str | None, usable: bool) -> int:
        """One row per item, its price in the last column. Returns the next free row."""
        for item in items:
            grid.addWidget(self._rule(look), row, 0, 1, price_column + 1)
            row += 1
            name = item.get("name", item["id"])
            cell = self._name_cell(name)
            cell.setToolTip(item.get("description", ""))
            grid.addWidget(cell, row, 0)
            owner = item.get("owner")
            if item.get("unique") and owner:
                # Only one of these exists on the server, and someone has it.
                mine = str(owner).lower() == api.username().lower()
                taken = QLabel("Yours" if mine else "Taken")
                taken.setAlignment(Qt.AlignmentFlag.AlignCenter)
                taken.setStyleSheet(f"color: {look.dim.name()};")
                taken.setToolTip("You have the only one on the server. It is back on sale if it is lost." if mine
                                 else f"{owner} has the only one on the server. It is back on sale if it is lost.")
                grid.addWidget(taken, row, price_column, Qt.AlignmentFlag.AlignVCenter)
            elif item.get("avatar_only") and self.me.get("class") != AVATAR:
                # The server sells this to the Avatar alone.
                only = QLabel("Avatar only")
                only.setAlignment(Qt.AlignmentFlag.AlignCenter)
                only.setStyleSheet(f"color: {look.dim.name()};")
                only.setToolTip("Only the Avatar can buy this.")
                only.setAccessibleName(f"{name}: only the Avatar can buy this")
                grid.addWidget(only, row, price_column, Qt.AlignmentFlag.AlignVCenter)
            else:
                button = self._price_button(look, int(item["cost"]),
                                            lambda _=False, i=item, n=name, u=usable, e=element_name:
                                            self._buy(i["id"], n, int(i["cost"]), int(i.get("max", 1)), u, e))
                button.setAccessibleName(f"{name}, {_points(int(item['cost']))} points")
                if item.get("unique") and button.isEnabled():
                    button.setToolTip(f"Buy for {_points(int(item['cost']))} points. Only one exists on the server.")
                grid.addWidget(button, row, price_column, Qt.AlignmentFlag.AlignVCenter)
            row += 1
        return row

    def _rule(self, look: _Look) -> QFrame:
        line = QFrame()
        line.setFixedHeight(1)
        line.setStyleSheet(f"background: {look.line.name()};")
        return line

    def _name_cell(self, name: str) -> QLabel:
        label = QLabel(name)
        label.setTextFormat(Qt.TextFormat.PlainText)
        label.setMinimumHeight(ROW_HEIGHT)
        return label

    def _price_button(self, look: _Look, cost: int, on_click) -> QPushButton:
        button = QPushButton(_points(cost))
        button.setFixedSize(PRICE_WIDTH, ROW_HEIGHT - 8)
        button.setFocusPolicy(Qt.FocusPolicy.TabFocus)
        button.setStyleSheet(f"""
            QPushButton {{
                background: {look.wash.name()}; color: {look.text.name()};
                border: 1px solid transparent; border-radius: 6px; padding: 0 4px; margin: 0;
            }}
            QPushButton:hover {{ background: {look.wash_hover.name()}; }}
            QPushButton:pressed {{ background: {look.wash_down.name()}; }}
            QPushButton:focus {{ border: 1px solid {look.edge.name()}; }}
            QPushButton:disabled {{ background: transparent; color: {look.dim.name()}; }}
        """)
        if cost > self.balance:
            button.setEnabled(False)
            button.setToolTip(f"You need {_points(cost - self.balance)} more points.")
        else:
            button.setCursor(Qt.CursorShape.PointingHandCursor)
            button.setToolTip(f"Buy for {_points(cost)} points")
            button.clicked.connect(on_click)
        return button

    # ---- moving between the screens --------------------------------------------
    def _intro_done(self) -> None:
        self._mark_intro_seen()
        self._render()
        self._focus_chip()

    def _start_choosing(self) -> None:
        self._choosing = True
        self._render()
        self._focus_chip()

    def _stop_choosing(self) -> None:
        self._choosing = False
        self._render()
        self.change.setFocus(Qt.FocusReason.OtherFocusReason)

    def _focus_chip(self) -> None:
        chip = self._chips.get(self.me.get("class") or "") or next(iter(self._chips.values()), None)
        if chip is not None and self.body.currentIndex() == CHOOSE_PAGE:
            chip.setFocus(Qt.FocusReason.TabFocusReason)

    # ---- actions ---------------------------------------------------------------
    def _busy(self, busy: bool) -> None:
        self.setEnabled(not busy)

    def _buy(self, offer_id: str, label: str, cost: int, most: int, usable: bool, element_name: str | None) -> None:
        warning = None
        if not usable and element_name:
            warning = (f"You are {_a(self._class_name(self.me.get('class')))}: you cannot cast "
                       f"{element_name.lower()} scrolls yourself. Buy this only to give it away.")
        elif not usable:
            warning = "Your bending class cannot use this."
        dialog = _ConfirmPurchase(self, label, cost, most, self.balance, warning)
        if dialog.exec() != QDialog.DialogCode.Accepted:
            return
        amount = dialog.amount()
        bought = f"{amount}× {label}" if amount > 1 else label
        self._busy(True)

        def work():
            return api.claim(offer_id, amount)

        def done(fut):
            self._busy(False)
            try:
                reply = fut.result()
            except api.ApiError as e:
                showWarning(f"Purchase failed: {e}")
                self.on_reload()
                return
            tooltip(f"AnkiCraft: bought {bought}", period=3000)
            self.on_account(reply)

        self.mw.taskman.run_in_background(work, done)

    def _choose(self, class_id: str) -> None:
        mine = self.me.get("class")
        if class_id == mine:
            self._stop_choosing()
            return
        chosen = next((c for c in self.cat.get("classes", []) if c["id"] == class_id), None)
        if chosen is None:
            return
        name = chosen.get("name", class_id)
        to_avatar = class_id == AVATAR
        cost = int(chosen.get("cost", 0)) if to_avatar else self._change_cost() if mine else 0
        if cost > self.balance:
            showInfo(f"Becoming {'the Avatar' if to_avatar else _a(name)} costs {_points(cost)} points. "
                     f"You need {_points(cost - self.balance)} more.")
            return

        # A free pick of an element is made at once: it can be changed back as freely.
        # Paying, or giving up the Avatar title, is asked first.
        if to_avatar or cost > 0 or mine == AVATAR:
            price = f"for {_points(cost)} points" if cost > 0 else "for free"
            if to_avatar:
                text = (f"Become the Avatar {price}?\n\n"
                        "Every element's scrolls will work for you. There is only one Avatar on the server, "
                        "and the title is yours until you pick a single element again.")
            else:
                element = self._element_word(chosen.get("element"))
                text = f"Become {_a(name)} {price}?\n\nOn the Minecraft server you will bend {element}: only {element} scrolls will work for you."
                if mine == AVATAR:
                    text += ("\n\nYou will stop being the Avatar, and someone else can claim the title. "
                             "The points you paid for it are not returned.")
                elif mine:
                    text += f"\n\nYour {self._element_word(mine)} scrolls stay yours, but you will not be able to cast them."
            if QMessageBox.question(self, "Bending class", text) != QMessageBox.StandardButton.Yes:
                return
        self._busy(True)

        def work():
            return api.set_bending_class(class_id)

        def done(fut):
            self._busy(False)
            try:
                reply = fut.result()
            except api.ApiError as e:
                showWarning(f"Could not change your bending class: {e}")
                self.on_reload()  # e.g. someone else just became the Avatar
                return
            if reply.get("message"):
                tooltip("AnkiCraft: " + reply["message"], period=4000)
            if isinstance(reply.get("bending"), dict):
                self.me = reply["bending"]
            # Straight to the shop, open on what they can now use.
            self._choosing = False
            self._tab = class_id if class_id != AVATAR else self._tab
            self._render()
            self.on_account(reply)
            self.on_reload()  # the catalog says who the Avatar is

        self.mw.taskman.run_in_background(work, done)
