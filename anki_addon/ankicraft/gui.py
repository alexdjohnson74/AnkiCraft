"""AnkiCraft menu in Anki's menu bar, the Shop window, and the Link dialog."""
from __future__ import annotations

import webbrowser

from aqt.qt import (
    QAbstractItemView,
    QAction,
    QDialog,
    QFormLayout,
    QFrame,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QListWidget,
    QListWidgetItem,
    QMenu,
    QMessageBox,
    QPalette,
    QPushButton,
    QSpinBox,
    QStackedWidget,
    QTableWidget,
    QTableWidgetItem,
    QVBoxLayout,
    QWidget,
    Qt,
)
from aqt.utils import showInfo, showWarning, tooltip

from . import api, tracker, updater
from .bending import BendingPanel

PKG = __name__.split(".")[0]
GUIDE_URL = "https://github.com/alexdjohnson74/AnkiCraft/blob/main/docs/AnkiCraft-Player-Guide.pdf"
RELEASES_URL = "https://github.com/alexdjohnson74/AnkiCraft/releases"

_shop: "ShopDialog | None" = None


# ---------------------------------------------------------------------------
# Menu bar
# ---------------------------------------------------------------------------

def setup_menu(mw) -> None:
    menu = QMenu("AnkiCraft", mw)
    # Sit next to Tools, before Help, like other big add-ons do.
    mw.form.menubar.insertMenu(mw.form.menuHelp.menuAction(), menu)

    shop = menu.addAction("Shop")
    shop.triggered.connect(lambda: open_shop(mw))
    menu.addSeparator()
    link = menu.addAction("Link Minecraft account...")
    link.triggered.connect(lambda: LinkDialog(mw).exec())
    menu.addSeparator()
    guide = menu.addAction("Setup guide (PDF)")
    guide.triggered.connect(lambda: webbrowser.open(GUIDE_URL))

    # macOS: Qt guesses a role from an action's text and moves matches into the
    # application menu. "Setup..." matches the Preferences heuristic, which made
    # this item hijack Anki > Preferences. NoRole keeps every item where it is.
    update = menu.addAction("Check for updates")
    update.triggered.connect(lambda: updater.check(manual=True))

    for action in (shop, link, guide, update):
        action.setMenuRole(QAction.MenuRole.NoRole)


def open_shop(mw) -> None:
    global _shop
    cfg = mw.addonManager.getConfig(PKG) or {}
    if not cfg.get("link_token"):
        if LinkDialog(mw).exec() != QDialog.DialogCode.Accepted:
            return
    if _shop is None:
        _shop = ShopDialog(mw)
    _shop.show()
    _shop.raise_()
    _shop.activateWindow()
    _shop.refresh()


# ---------------------------------------------------------------------------
# Link dialog
# ---------------------------------------------------------------------------

class LinkDialog(QDialog):
    def __init__(self, mw):
        super().__init__(mw)
        self.mw = mw
        self.cfg = mw.addonManager.getConfig(PKG) or {}
        self.setWindowTitle("AnkiCraft: link your Minecraft account")
        self.setMinimumWidth(460)

        root = QVBoxLayout(self)
        intro = QLabel(
            "In Minecraft, on the server, type <b>/ankicraft link</b>. "
            "Then enter what it gives you here. You only do this once."
        )
        intro.setWordWrap(True)
        root.addWidget(intro)

        form = QFormLayout()
        self.url_edit = QLineEdit(self.cfg.get("server_url", ""))
        self.url_edit.setPlaceholderText("http://165.217.128.175:9198")
        self.user_edit = QLineEdit(self.cfg.get("mc_username", ""))
        self.user_edit.setPlaceholderText("Exactly as it appears in game")
        self.code_edit = QLineEdit()
        self.code_edit.setPlaceholderText("8-letter code from /ankicraft link")
        form.addRow("Server URL", self.url_edit)
        form.addRow("Minecraft username", self.user_edit)
        form.addRow("Link code", self.code_edit)
        root.addLayout(form)

        self.status = QLabel("Linked ✔" if self.cfg.get("link_token") else "Not linked yet")
        root.addWidget(self.status)

        btns = QHBoxLayout()
        btns.addStretch()
        cancel = QPushButton("Cancel")
        cancel.clicked.connect(self.reject)
        self.link_btn = QPushButton("Link")
        self.link_btn.setDefault(True)
        self.link_btn.clicked.connect(self._link)
        btns.addWidget(cancel)
        btns.addWidget(self.link_btn)
        root.addLayout(btns)

    def _link(self):
        url = self.url_edit.text().strip().rstrip("/")
        user = self.user_edit.text().strip()
        code = self.code_edit.text().strip()
        if not (url and user and code):
            showWarning("Fill in all three fields first.")
            return
        if not url.startswith("http"):
            url = "http://" + url
        self.cfg["server_url"] = url
        self.cfg["mc_username"] = user
        self.mw.addonManager.writeConfig(PKG, self.cfg)
        self.link_btn.setEnabled(False)
        self.status.setText("Linking...")

        def work():
            return api.link(user, code)

        def done(fut):
            self.link_btn.setEnabled(True)
            try:
                resp = fut.result()
            except api.ApiError as e:
                self.status.setText("Not linked yet")
                showWarning(f"Link failed: {e}")
                return
            self.cfg["link_token"] = resp["token"]
            self.mw.addonManager.writeConfig(PKG, self.cfg)
            tooltip("AnkiCraft: account linked")
            self.accept()

        self.mw.taskman.run_in_background(work, done)


# ---------------------------------------------------------------------------
# Shop
# ---------------------------------------------------------------------------

class ShopDialog(QDialog):
    def __init__(self, mw):
        super().__init__(mw)
        self.mw = mw
        self.catalog: list[dict] = []
        self.balance = 0
        # What the list on the left holds: ("bending", name) or ("category", name).
        self._rows: list[tuple[str, str]] = []
        self.setWindowTitle("AnkiCraft Shop")
        self.setMinimumSize(820, 560)
        self.resize(940, 680)
        self.setWindowFlag(Qt.WindowType.Window, True)
        self._build()

    # ---- layout --------------------------------------------------------------
    def _build(self):
        root = QVBoxLayout(self)

        top = QHBoxLayout()
        self.balance_label = QLabel("Balance: ...")
        f = self.balance_label.font()
        f.setPointSize(f.pointSize() + 5)
        f.setBold(True)
        self.balance_label.setFont(f)
        top.addWidget(self.balance_label)
        top.addStretch()
        refresh_btn = QPushButton("Refresh")
        refresh_btn.clicked.connect(self.refresh)
        top.addWidget(refresh_btn)
        root.addLayout(top)

        self.pending_label = QLabel("")
        self.pending_label.setWordWrap(True)
        root.addWidget(self.pending_label)

        # A hairline in the window's own grey: the stock sunken line is near black in light themes.
        line = QFrame()
        line.setFixedHeight(1)
        pal = self.palette()
        ink, paper = pal.color(QPalette.ColorRole.WindowText), pal.color(QPalette.ColorRole.Window)
        line.setStyleSheet("background: rgb(%d, %d, %d);" % tuple(
            round(0.14 * a + 0.86 * b) for a, b in ((ink.red(), paper.red()), (ink.green(), paper.green()), (ink.blue(), paper.blue()))))
        root.addWidget(line)

        middle = QHBoxLayout()
        self.categories = QListWidget()
        self.categories.setMaximumWidth(150)
        self.categories.currentRowChanged.connect(self._show_category)
        middle.addWidget(self.categories)

        # Right side: the plain item list, or the Bending screen.
        self.pages = QStackedWidget()
        middle.addWidget(self.pages, 1)
        root.addLayout(middle, 1)

        items_page = QWidget()
        page = QVBoxLayout(items_page)
        page.setContentsMargins(0, 0, 0, 0)
        self.items = QTableWidget(0, 2)
        self.items.setHorizontalHeaderLabels(["Item", "Points"])
        self.items.horizontalHeader().setStretchLastSection(False)
        self.items.setColumnWidth(1, 110)
        self.items.horizontalHeader().setSectionResizeMode(0, self.items.horizontalHeader().ResizeMode.Stretch)
        self.items.verticalHeader().setVisible(False)
        self.items.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        self.items.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        self.items.setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
        self.items.itemSelectionChanged.connect(self._update_total)
        self.items.itemDoubleClicked.connect(lambda _i: self._buy())
        page.addWidget(self.items, 1)

        bottom = QHBoxLayout()
        self.selected_label = QLabel("Select an item")
        bottom.addWidget(self.selected_label, 1)
        bottom.addWidget(QLabel("Qty"))
        self.qty = QSpinBox()
        self.qty.setRange(1, 64)
        self.qty.valueChanged.connect(self._update_total)
        bottom.addWidget(self.qty)
        self.total_label = QLabel("")
        bottom.addWidget(self.total_label)
        self.buy_btn = QPushButton("Buy: delivered on next login")
        self.buy_btn.setEnabled(False)
        self.buy_btn.clicked.connect(self._buy)
        bottom.addWidget(self.buy_btn)
        page.addLayout(bottom)

        hint = QLabel("Good = 1 point, Easy = 2 points. Double-click an item to buy it.")
        hint.setStyleSheet("color: gray")
        page.addWidget(hint)
        self.pages.addWidget(items_page)

        self.bending = BendingPanel(self.mw, on_account=self._account_changed, on_reload=self.refresh)
        self.pages.addWidget(self.bending)

    # ---- data ------------------------------------------------------------------
    def refresh(self):
        def after_flush(_):
            def work():
                return api.status(), api.catalog()

            def done(fut):
                try:
                    status, cat = fut.result()
                except api.ApiError as err:
                    cached = tracker.cached()
                    self.balance = int(cached.get("last_balance", 0))
                    self.balance_label.setText(f"Balance: {self.balance} points (offline)")
                    self.pending_label.setText(f"Could not reach the server: {err}")
                    return
                tracker.remember_status(status)
                self.balance = int(status.get("balance", 0))
                self.balance_label.setText(f"Balance: {self.balance} points")
                self._show_pending(status.get("pending", []), "Nothing waiting for delivery.")
                problem = tracker.send_problem()
                if problem:
                    self.pending_label.setText(self.pending_label.text() + "\n" + problem)
                bending = cat.get("bending") if isinstance(cat.get("bending"), dict) else None
                self.bending.set_data(bending, status.get("bending"), self.balance)
                self._load_catalog(cat.get("rewards", []), bending)
                self._update_total()

            self.mw.taskman.run_in_background(work, done)

        tracker.flush(blocking=False, on_done=after_flush)

    def _show_pending(self, pending: list[dict], when_empty: str | None = None):
        if pending:
            items = ", ".join(f"{p['amount']}× {p['display']}" for p in pending)
            self.pending_label.setText(f"Waiting for your next login: {items}")
        elif when_empty is not None:
            self.pending_label.setText(when_empty)

    def _account_changed(self, reply: dict):
        """The server answered a purchase or a class change made on the Bending screen."""
        tracker.remember_status(reply)
        self.balance = int(reply.get("balance", self.balance))
        self.balance_label.setText(f"Balance: {self.balance} points")
        self._show_pending(reply.get("pending", []))
        self.bending.set_balance(self.balance)

    def _load_catalog(self, rewards: list[dict], bending: dict | None = None):
        self.catalog = rewards
        row = self.categories.currentRow()
        current = self._rows[row] if 0 <= row < len(self._rows) else None
        rows: list[tuple[str, str]] = []
        if bending:
            rows.append(("bending", bending.get("category") or "Bending"))
        for r in rewards:
            c = r.get("category", "Items")
            if ("category", c) not in rows:
                rows.append(("category", c))
        self._rows = rows
        self.categories.blockSignals(True)
        self.categories.clear()
        for kind, name in rows:
            item = QListWidgetItem(name)
            if kind == "bending":
                f = item.font()
                f.setBold(True)
                item.setFont(f)
            self.categories.addItem(item)
        self.categories.blockSignals(False)
        idx = rows.index(current) if current in rows else 0
        if rows:
            self.categories.setCurrentRow(idx)
            self._show_category(idx)

    def _show_category(self, row: int):
        if 0 <= row < len(self._rows) and self._rows[row][0] == "bending":
            self.pages.setCurrentWidget(self.bending)
            return
        self.pages.setCurrentIndex(0)
        self._fill_items(row)

    def _fill_items(self, row: int):
        cat = self._rows[row][1] if 0 <= row < len(self._rows) and self._rows[row][0] == "category" else None
        self.items.setRowCount(0)
        for r in self.catalog:
            if r.get("category", "Items") != cat:
                continue
            row = self.items.rowCount()
            self.items.insertRow(row)
            name = QTableWidgetItem(r["display"])
            name.setData(Qt.ItemDataRole.UserRole, r["id"])
            bundle = int(r.get("amount", 1))
            if r.get("owner"):
                price_txt = f"Owned by {r['owner']}"
            elif bundle > 1:
                price_txt = f"{r['cost']:,} / set of {bundle}"
            elif r["type"] == "item" and int(r.get("max", 1)) > 1:
                price_txt = f"{r['cost']:,} each"
            else:
                price_txt = f"{r['cost']:,}"
            price = QTableWidgetItem(price_txt)
            price.setTextAlignment(Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignVCenter)
            if r.get("unique"):
                name.setToolTip("Only one exists on the server. It is lost if its owner dies, "
                                "and then returns to the shop.")
            if r["cost"] > self.balance or r.get("owner"):
                name.setForeground(Qt.GlobalColor.gray)
                price.setForeground(Qt.GlobalColor.gray)
            self.items.setItem(row, 0, name)
            self.items.setItem(row, 1, price)
        self._update_total()

    def _selected(self) -> dict | None:
        rows = self.items.selectionModel().selectedRows() if self.items.selectionModel() else []
        if not rows:
            return None
        rid = self.items.item(rows[0].row(), 0).data(Qt.ItemDataRole.UserRole)
        return next((r for r in self.catalog if r["id"] == rid), None)

    def _update_total(self):
        r = self._selected()
        if not r:
            self.selected_label.setText("Select an item")
            self.total_label.setText("")
            self.buy_btn.setEnabled(False)
            self.qty.setEnabled(False)
            return
        max_units = 1 if r["type"] == "pet" else int(r.get("max", 1))
        self.qty.setEnabled(max_units > 1)
        self.qty.blockSignals(True)
        self.qty.setRange(1, max_units)
        self.qty.blockSignals(False)
        total = r["cost"] * self.qty.value()
        self.selected_label.setText(r["display"])
        self.total_label.setText(f"Total: {total:,} pts")
        affordable = total <= self.balance
        if r.get("owner"):
            self.buy_btn.setEnabled(False)
            self.buy_btn.setText(f"Only one exists: {r['owner']} has it")
            return
        self.buy_btn.setEnabled(affordable)
        self.buy_btn.setText("Buy: delivered on next login" if affordable else f"Need {total - self.balance:,} more points")

    def _buy(self):
        r = self._selected()
        if not r:
            return
        amount = self.qty.value()
        total = r["cost"] * amount
        if total > self.balance:
            return
        label = f"{amount}× {r['display']}" if amount > 1 else r["display"]
        ok = QMessageBox.question(
            self, "Confirm purchase",
            f"Buy {label} for {total:,} points?\n\nIt will be delivered the next time you log in "
            f"(or right away if you're online).",
        )
        if ok != QMessageBox.StandardButton.Yes:
            return
        self.buy_btn.setEnabled(False)

        def work():
            return api.claim(r["id"], amount)

        def done(fut):
            try:
                resp = fut.result()
            except api.ApiError as e:
                showWarning(f"Purchase failed: {e}")
                self.refresh()  # e.g. someone else just bought a one-of-a-kind item
                return
            tracker.remember_status(resp)
            self.balance = int(resp.get("balance", self.balance))
            self.balance_label.setText(f"Balance: {self.balance} points")
            self._show_pending(resp.get("pending", []))
            self.bending.set_balance(self.balance)
            tooltip(f"AnkiCraft: bought {label}", period=3000)
            if r.get("unique"):
                r["owner"] = "you"
            self._fill_items(self.categories.currentRow())

        self.mw.taskman.run_in_background(work, done)


# Backwards-compatible name used by __init__.py in earlier versions.
def open_dialog(mw):
    open_shop(mw)
