"""Tools → AnkiCraft dialog: link account, see balance, claim rewards."""
from __future__ import annotations

from aqt.qt import (
    QComboBox,
    QDialog,
    QFormLayout,
    QGroupBox,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QPushButton,
    QSpinBox,
    QVBoxLayout,
    Qt,
)
from aqt.utils import showInfo, showWarning, tooltip

from . import api, tracker

PKG = __name__.split(".")[0]


class AnkiCraftDialog(QDialog):
    def __init__(self, mw):
        super().__init__(mw)
        self.mw = mw
        self.setWindowTitle("AnkiCraft")
        self.setMinimumWidth(420)
        self.cfg = mw.addonManager.getConfig(PKG) or {}
        self.catalog: list[dict] = []
        self._build()
        self._refresh()

    # ---- layout ----------------------------------------------------------
    def _build(self):
        root = QVBoxLayout(self)

        # Link box
        link_box = QGroupBox("Server link")
        form = QFormLayout(link_box)
        self.url_edit = QLineEdit(self.cfg.get("server_url", ""))
        self.url_edit.setPlaceholderText("http://play.example.com:25580")
        self.user_edit = QLineEdit(self.cfg.get("mc_username", ""))
        self.user_edit.setPlaceholderText("Your Minecraft username")
        self.code_edit = QLineEdit()
        self.code_edit.setPlaceholderText("Code from /ankicraft link in game")
        form.addRow("Server URL", self.url_edit)
        form.addRow("Minecraft username", self.user_edit)
        form.addRow("Link code", self.code_edit)
        link_btn = QPushButton("Link")
        link_btn.clicked.connect(self._link)
        form.addRow("", link_btn)
        self.link_status = QLabel("")
        form.addRow("", self.link_status)
        root.addWidget(link_box)

        # Balance box
        bal_box = QGroupBox("Balance")
        bal_layout = QVBoxLayout(bal_box)
        self.balance_label = QLabel("Balance: –")
        self.unsent_label = QLabel("")
        self.pending_label = QLabel("")
        self.pending_label.setWordWrap(True)
        bal_layout.addWidget(self.balance_label)
        bal_layout.addWidget(self.unsent_label)
        bal_layout.addWidget(self.pending_label)
        refresh_btn = QPushButton("Send reviews & refresh")
        refresh_btn.clicked.connect(self._refresh)
        bal_layout.addWidget(refresh_btn)
        root.addWidget(bal_box)

        # Claim box
        claim_box = QGroupBox("Claim a reward")
        claim_layout = QVBoxLayout(claim_box)
        self.category_combo = QComboBox()
        self.category_combo.currentIndexChanged.connect(self._fill_rewards)
        claim_layout.addWidget(self.category_combo)
        row = QHBoxLayout()
        self.reward_combo = QComboBox()
        self.reward_combo.currentIndexChanged.connect(self._update_cost)
        self.amount_spin = QSpinBox()
        self.amount_spin.setRange(1, 64)
        self.amount_spin.valueChanged.connect(self._update_cost)
        row.addWidget(self.reward_combo, 3)
        row.addWidget(self.amount_spin, 1)
        claim_layout.addLayout(row)
        self.cost_label = QLabel("")
        claim_layout.addWidget(self.cost_label)
        claim_btn = QPushButton("Claim – delivered on next login")
        claim_btn.clicked.connect(self._claim)
        claim_layout.addWidget(claim_btn)
        root.addWidget(claim_box)

        note = QLabel("Good = 1 point, Easy = 2 points. Again/Hard earn nothing.")
        note.setAlignment(Qt.AlignmentFlag.AlignCenter)
        root.addWidget(note)

    # ---- actions ----------------------------------------------------------
    def _save_cfg(self):
        self.cfg["server_url"] = self.url_edit.text().strip()
        self.cfg["mc_username"] = self.user_edit.text().strip()
        self.mw.addonManager.writeConfig(PKG, self.cfg)

    def _link(self):
        self._save_cfg()
        code = self.code_edit.text().strip()
        if not (self.cfg["server_url"] and self.cfg["mc_username"] and code):
            showWarning("Fill in server URL, username and link code first.")
            return

        def work():
            return api.link(self.cfg["mc_username"], code)

        def done(fut):
            try:
                resp = fut.result()
            except api.ApiError as e:
                showWarning(f"Link failed: {e}")
                return
            self.cfg["link_token"] = resp["token"]
            self.mw.addonManager.writeConfig(PKG, self.cfg)
            self.code_edit.clear()
            self.link_status.setText("Linked ✔")
            tooltip("AnkiCraft: account linked")
            self._refresh()

        self.mw.taskman.run_in_background(work, done)

    def _refresh(self):
        g, e = tracker.unsent()
        self.unsent_label.setText(f"Unsent this session: {g} Good, {e} Easy")
        self.link_status.setText("Linked ✔" if self.cfg.get("link_token") else "Not linked")
        if not self.cfg.get("link_token"):
            cached = tracker.cached()
            self.balance_label.setText(f"Balance (cached): {cached.get('last_balance', 0)}")
            return

        def after_flush(_):
            def work():
                return api.status(), api.catalog()

            def done(fut):
                try:
                    status, cat = fut.result()
                except api.ApiError as e:
                    cached = tracker.cached()
                    self.balance_label.setText(f"Balance (cached): {cached.get('last_balance', 0)}")
                    self.pending_label.setText(f"Offline: {e}")
                    return
                tracker.remember_status(status)
                self.balance_label.setText(f"Balance: {status.get('balance', 0)} points")
                g2, e2 = tracker.unsent()
                self.unsent_label.setText(f"Unsent: {g2} Good, {e2} Easy")
                pending = status.get("pending", [])
                if pending:
                    items = ", ".join(f"{p['amount']}× {p['display']}" for p in pending)
                    self.pending_label.setText(f"Waiting for your next login: {items}")
                else:
                    self.pending_label.setText("Nothing waiting for delivery.")
                self._load_catalog(cat.get("rewards", []))

            self.mw.taskman.run_in_background(work, done)

        tracker.flush(blocking=False, on_done=after_flush)

    def _load_catalog(self, rewards: list[dict]):
        self.catalog = rewards
        current_cat = self.category_combo.currentText()
        cats: list[str] = []
        for r in rewards:
            c = r.get("category", "Items")
            if c not in cats:
                cats.append(c)
        self.category_combo.blockSignals(True)
        self.category_combo.clear()
        self.category_combo.addItems(cats)
        if current_cat in cats:
            self.category_combo.setCurrentText(current_cat)
        self.category_combo.blockSignals(False)
        self._fill_rewards()

    def _fill_rewards(self):
        cat = self.category_combo.currentText()
        current = self.reward_combo.currentData()
        self.reward_combo.blockSignals(True)
        self.reward_combo.clear()
        for r in self.catalog:
            if r.get("category", "Items") != cat:
                continue
            bundle = int(r.get("amount", 1))
            if bundle > 1:
                per = f" per set of {bundle}"
            elif r["type"] == "item" and int(r.get("max", 1)) > 1:
                per = " each"
            else:
                per = ""
            self.reward_combo.addItem(f"{r['display']}  ({r['cost']} pts{per})", r["id"])
        if current is not None:
            idx = self.reward_combo.findData(current)
            if idx >= 0:
                self.reward_combo.setCurrentIndex(idx)
        self.reward_combo.blockSignals(False)
        self._update_cost()

    def _selected(self) -> dict | None:
        rid = self.reward_combo.currentData()
        return next((r for r in self.catalog if r["id"] == rid), None)

    def _update_cost(self):
        r = self._selected()
        if not r:
            self.cost_label.setText("")
            return
        if r["type"] == "pet":
            self.amount_spin.setRange(1, 1)
        else:
            self.amount_spin.setRange(1, int(r.get("max", 64)))
        total = r["cost"] * self.amount_spin.value()
        self.cost_label.setText(f"Cost: {total} points")

    def _claim(self):
        r = self._selected()
        if not r:
            return
        amount = self.amount_spin.value()

        def work():
            return api.claim(r["id"], amount)

        def done(fut):
            try:
                resp = fut.result()
            except api.ApiError as e:
                showWarning(f"Claim failed: {e}")
                return
            tracker.remember_status(resp)
            showInfo(
                f"Queued {amount}× {r['display']}.\n"
                f"It will appear the next time you log in.\n"
                f"Remaining balance: {resp.get('balance', '?')} points."
            )
            self._refresh()

        self.mw.taskman.run_in_background(work, done)


def open_dialog(mw):
    dlg = AnkiCraftDialog(mw)
    dlg.exec()
