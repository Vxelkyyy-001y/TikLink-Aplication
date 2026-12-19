import configparser
import threading
import time
import uuid
import sys
import tkinter as tk
from pathlib import Path
from tkinter import messagebox, ttk
from urllib.parse import quote

import requests

APP_DIR = Path(sys.executable).resolve().parent if getattr(sys, "frozen", False) else Path(__file__).resolve().parent
CONFIG_FILE = APP_DIR / "config.ini"
BG = "#121212"
PANEL = "#242424"
ORANGE = "#FF7900"
WHITE = "#FFFFFF"
MUTED = "#BDBDBD"


class FirebaseClient:
    def __init__(self, api_key: str, database_url: str):
        self.api_key = api_key.strip()
        self.database_url = database_url.strip().rstrip("/")
        self.id_token = None
        self.refresh_token = None
        self.uid = None
        self.session = requests.Session()

    @property
    def configured(self):
        return bool(self.api_key and self.database_url and
                    not self.api_key.startswith("YOUR_") and "YOUR_PROJECT" not in self.database_url)

    def login(self, email: str, password: str):
        url = f"https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key={quote(self.api_key)}"
        response = self.session.post(url, json={"email": email, "password": password,
                                                "returnSecureToken": True}, timeout=20)
        response.raise_for_status()
        data = response.json()
        self.id_token = data["idToken"]
        self.refresh_token = data["refreshToken"]
        self.uid = data["localId"]
        if self.db_get(f"admins/{self.uid}") is not True:
            raise RuntimeError(f"Akun belum menjadi Admin. Pastikan /admins/{self.uid} bernilai true.")

    def refresh(self):
        if not self.refresh_token:
            raise RuntimeError("Sesi Firebase habis. Login kembali.")
        url = f"https://securetoken.googleapis.com/v1/token?key={quote(self.api_key)}"
        response = self.session.post(url, data={"grant_type": "refresh_token",
                                                "refresh_token": self.refresh_token}, timeout=20)
        response.raise_for_status()
        data = response.json()
        self.id_token = data["id_token"]
        self.refresh_token = data["refresh_token"]
        self.uid = data.get("user_id", self.uid)

    def db_request(self, method: str, path: str, payload=None):
        if not self.id_token:
            raise RuntimeError("Belum login Firebase.")
        url = f"{self.database_url}/{path.strip('/')}.json?auth={quote(self.id_token)}"
        response = self.session.request(method, url, json=payload, timeout=25)
        if response.status_code == 401:
            self.refresh()
            url = f"{self.database_url}/{path.strip('/')}.json?auth={quote(self.id_token)}"
            response = self.session.request(method, url, json=payload, timeout=25)
        if not response.ok:
            try:
                detail = response.json()
            except Exception:
                detail = response.text
            raise RuntimeError(f"Firebase HTTP {response.status_code}: {detail}")
        if not response.text or response.text == "null":
            return None
        return response.json()

    def db_get(self, path: str):
        return self.db_request("GET", path)

    def db_put(self, path: str, payload):
        return self.db_request("PUT", path, payload)

    def db_patch(self, path: str, payload):
        return self.db_request("PATCH", path, payload)


class TikLinkAdmin:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("TikLink Controller — Admin")
        self.root.geometry("980x760")
        self.root.minsize(800, 620)
        self.root.configure(bg=BG)
        self.firebase = None
        self.clients = {}
        self._refreshing = False
        self._sending = False
        self.alerted_signatures = set()
        self.alerted_batches = set()
        self._load_config()
        self._login_screen()
        self.root.protocol("WM_DELETE_WINDOW", self._close)

    def _close(self):
        self.root.destroy()

    def _load_config(self):
        cfg = configparser.ConfigParser()
        cfg.read(CONFIG_FILE, encoding="utf-8")
        self.api_key = cfg.get("firebase", "api_key", fallback="YOUR_FIREBASE_WEB_API_KEY")
        self.database_url = cfg.get("firebase", "database_url", fallback="https://YOUR_PROJECT-default-rtdb.asia-southeast1.firebasedatabase.app")

    def _clear(self):
        for child in self.root.winfo_children():
            child.destroy()

    def _title(self, subtitle):
        top = tk.Frame(self.root, bg=BG)
        top.pack(fill="x", padx=26, pady=(22, 14))
        tk.Label(top, text="TikLink Admin", bg=BG, fg=WHITE,
                 font=("Segoe UI", 25, "bold")).pack(anchor="w")
        tk.Label(top, text=subtitle, bg=BG, fg=MUTED,
                 font=("Segoe UI", 10)).pack(anchor="w", pady=(4, 0))

    def _login_screen(self):
        self._clear()
        self._title("Windows • Orange Dark")
        card = tk.Frame(self.root, bg=PANEL, padx=24, pady=24)
        card.pack(fill="x", padx=26, pady=10)
        tk.Label(card, text="Login administrator", bg=PANEL, fg=WHITE,
                 font=("Segoe UI", 16, "bold")).pack(anchor="w", pady=(0, 14))
        self.email = self._entry(card, "Email Admin")
        self.password = self._entry(card, "Password", show="•")
        tk.Button(card, text="LOGIN", command=self._login, bg=ORANGE, fg=WHITE,
                  activebackground=ORANGE, activeforeground=WHITE, relief="flat",
                  font=("Segoe UI", 10, "bold"), padx=18, pady=10).pack(fill="x", pady=(10, 0))
        self.login_status = tk.Label(card, text="", bg=PANEL, fg=MUTED,
                                     font=("Segoe UI", 9), wraplength=820, justify="left")
        self.login_status.pack(anchor="w", pady=(12, 0))
        self.login_status.config(text="Firebase config terbaca." if self.firebase_configured()
                                 else "Isi config.ini di folder yang sama dengan EXE. Lihat README.md.")

    def firebase_configured(self):
        return bool(self.api_key and self.database_url and not self.api_key.startswith("YOUR_")
                    and "YOUR_PROJECT" not in self.database_url)

    def _entry(self, parent, hint, show=None):
        wrap = tk.Frame(parent, bg=PANEL)
        wrap.pack(fill="x", pady=6)
        tk.Label(wrap, text=hint, bg=PANEL, fg=MUTED,
                 font=("Segoe UI", 9)).pack(anchor="w")
        entry = tk.Entry(wrap, bg="#191919", fg=WHITE, insertbackground=WHITE,
                         relief="flat", font=("Segoe UI", 11), show=show)
        entry.pack(fill="x", ipady=9, pady=(4, 0))
        return entry

    def _login(self):
        if not self.firebase_configured():
            messagebox.showerror("Firebase belum dikonfigurasi", "Isi config.ini terlebih dahulu.")
            return
        email, password = self.email.get().strip(), self.password.get()
        if not email or not password:
            messagebox.showwarning("Login", "Email dan password wajib diisi.")
            return
        self.login_status.config(text="Menghubungkan ke Firebase...")

        def work():
            try:
                fb = FirebaseClient(self.api_key, self.database_url)
                fb.login(email, password)
                self.firebase = fb
                self.root.after(0, self._dashboard)
            except Exception as exc:
                err = str(exc)
                self.root.after(0, lambda err=err: self.login_status.config(text=f"Login gagal: {err}"))

        threading.Thread(target=work, daemon=True).start()

    def _dashboard(self):
        self._clear()
        self._title("Windows • Kirim tautan dan teks untuk disiapkan Client")
        self.readiness_banner = tk.Label(
            self.root, text="ONE-TAP • Belum ada sesi pengiriman.", bg=PANEL, fg=WHITE,
            font=("Segoe UI", 11, "bold"), justify="left", anchor="w", padx=16, pady=12)
        self.readiness_banner.pack(fill="x", padx=26, pady=(0, 8))

        form = tk.Frame(self.root, bg=PANEL, padx=18, pady=16)
        form.pack(fill="x", padx=26, pady=6)
        tk.Label(form, text="Perintah baru", bg=PANEL, fg=ORANGE,
                 font=("Segoe UI", 14, "bold")).pack(anchor="w", pady=(0, 8))
        tk.Label(form, text="URL TikTok LIVE (HTTPS)", bg=PANEL, fg=MUTED).pack(anchor="w")
        self.url_entry = tk.Entry(form, bg="#191919", fg=WHITE, insertbackground=WHITE,
                                  relief="flat", font=("Segoe UI", 10))
        self.url_entry.pack(fill="x", ipady=8, pady=(4, 10))
        tk.Label(form, text="Teks yang disiapkan di Client (pengiriman tetap manual)",
                 bg=PANEL, fg=MUTED).pack(anchor="w")
        self.comment_entry = tk.Text(form, height=3, bg="#191919", fg=WHITE,
                                     insertbackground=WHITE, relief="flat", font=("Segoe UI", 10))
        self.comment_entry.pack(fill="x", pady=(4, 10))
        self.send_button = tk.Button(form, text="SEND ALL", command=self._send_all,
                                     bg=ORANGE, fg=WHITE, activebackground=ORANGE,
                                     relief="flat", font=("Segoe UI", 10, "bold"), padx=18, pady=10)
        self.send_button.pack(fill="x")

        header = tk.Frame(self.root, bg=BG)
        header.pack(fill="x", padx=26, pady=(16, 6))
        tk.Label(header, text="Perangkat Client", bg=BG, fg=ORANGE,
                 font=("Segoe UI", 14, "bold")).pack(side="left")
        tk.Button(header, text="OFFLINEKAN DIPILIH", command=self._offline_selected,
                  bg=ORANGE, fg=WHITE, relief="flat", padx=14, pady=6).pack(side="right", padx=(8, 0))
        tk.Button(header, text="REFRESH", command=self._refresh_clients,
                  bg=PANEL, fg=ORANGE, relief="flat", padx=14, pady=6).pack(side="right")

        columns = ("name", "uid", "state", "tap", "queue", "last")
        self.tree = ttk.Treeview(self.root, columns=columns, show="headings", height=11)
        for key, title in (("name", "NAMA"), ("uid", "DEVICE ID"), ("state", "ONLINE"),
                           ("tap", "ONE-TAP"), ("queue", "BATCH"), ("last", "LAST SEEN")):
            self.tree.heading(key, text=title)
        self.tree.column("name", width=130)
        self.tree.column("uid", width=210)
        self.tree.column("state", width=75)
        self.tree.column("tap", width=130)
        self.tree.column("queue", width=170)
        self.tree.column("last", width=145)
        self.tree.pack(fill="both", expand=True, padx=26, pady=(0, 6))

        self.status = tk.Label(self.root, text="Siap.", bg=BG, fg=MUTED,
                               font=("Segoe UI", 9), anchor="w")
        self.status.pack(fill="x", padx=26, pady=(4, 18))
        style = ttk.Style()
        style.theme_use("clam")
        style.configure("Treeview", background="#202020", foreground=WHITE,
                        fieldbackground="#202020", rowheight=28, borderwidth=0)
        style.configure("Treeview.Heading", background="#303030", foreground=WHITE,
                        font=("Segoe UI", 9, "bold"), relief="flat")
        style.map("Treeview", background=[("selected", "#704000")])
        self._schedule_refresh()

    def _schedule_refresh(self):
        self._refresh_clients()
        self.root.after(5000, self._schedule_refresh)

    def _refresh_clients(self):
        if not self.firebase or self._refreshing:
            return
        self._refreshing = True
        self.status.config(text="Memuat daftar Client dan status One-Tap...")

        def work():
            try:
                data = self.firebase.db_get("clients") or {}
                clients = data if isinstance(data, dict) else {}
                self.clients = clients
                batch = self.firebase.db_get("currentBatch") or {}
                batch = batch if isinstance(batch, dict) else {}
                batch_id = str(batch.get("id", ""))
                batch_status = str(batch.get("status", ""))
                target_ids = list(batch.get("targetIds", []) or [])
                members = batch.get("members", {}) or {}
                if not isinstance(members, dict):
                    members = {}
                reports = self.firebase.db_get(f"oneTapReports/{batch_id}") or {} if batch_id else {}
                if not isinstance(reports, dict):
                    reports = {}
                now = int(time.time() * 1000)
                online_window_ms = 30000

                if batch_status.upper() == "RUNNING":
                    for uid in target_ids:
                        member = members.get(uid, {})
                        if not isinstance(member, dict) or str(member.get("state", "WAITING")).upper() != "WAITING":
                            continue
                        report = reports.get(uid, {})
                        report_status = str(report.get("status", "")).upper() if isinstance(report, dict) else ""
                        client = clients.get(uid, {})
                        if not isinstance(client, dict):
                            client = {}
                        seen = int(client.get("lastSeen", 0) or 0)
                        if report_status == "CLICKED":
                            update = {"state": "CLICKED", "clickedAt": int(report.get("updatedAt", now))}
                            self.firebase.db_patch(f"currentBatch/members/{uid}", update)
                            member.update(update)
                        elif (not bool(client.get("online", True)) or bool(client.get("forceOffline", False))
                              or seen <= 0 or now - seen >= online_window_ms):
                            update = {"state": "EXCLUDED", "excludedAt": now,
                                      "excludeReason": "HEARTBEAT_TIMEOUT"}
                            self.firebase.db_patch(f"currentBatch/members/{uid}", update)
                            member.update(update)
                            command_id = str(member.get("commandId", ""))
                            if command_id:
                                self.firebase.db_patch(f"commands/{uid}/{command_id}", {
                                    "status": "EXCLUDED", "clickStatus": "EXCLUDED", "excludedAt": now
                                })

                    clicked = sum(1 for uid in target_ids
                                  if str((members.get(uid) or {}).get("state", "WAITING")).upper() == "CLICKED")
                    excluded = sum(1 for uid in target_ids
                                   if str((members.get(uid) or {}).get("state", "WAITING")).upper() == "EXCLUDED")
                    waiting = len(target_ids) - clicked - excluded
                    if target_ids and waiting == 0:
                        final_status = "COMPLETED" if clicked > 0 else "NO_ACTIVE_CLIENTS"
                        self.firebase.db_patch("currentBatch", {
                            "status": final_status, "completedAt": now,
                            "successCount": clicked, "excludedCount": excluded, "waitingCount": 0
                        })
                        batch_status = final_status
                        batch.update({"status": final_status, "completedAt": now,
                                      "successCount": clicked, "excludedCount": excluded, "waitingCount": 0})
                        for uid in target_ids:
                            member = members.get(uid, {})
                            if not isinstance(member, dict):
                                continue
                            command_id = str(member.get("commandId", ""))
                            if not command_id:
                                continue
                            state = str(member.get("state", "WAITING")).upper()
                            if state == "CLICKED":
                                self.firebase.db_patch(f"commands/{uid}/{command_id}", {
                                    "status": "DONE", "clickStatus": "CLICKED", "completedAt": now
                                })
                            elif state == "EXCLUDED":
                                self.firebase.db_patch(f"commands/{uid}/{command_id}", {
                                    "status": "EXCLUDED", "clickStatus": "EXCLUDED", "excludedAt": now
                                })

                rows = []
                total_online = 0
                tap_success = sum(1 for uid in target_ids
                                  if str((members.get(uid) or {}).get("state", "WAITING")).upper() == "CLICKED")
                tap_excluded = sum(1 for uid in target_ids
                                   if str((members.get(uid) or {}).get("state", "WAITING")).upper() == "EXCLUDED")
                tap_waiting = max(0, len(target_ids) - tap_success - tap_excluded)
                for uid, client in clients.items():
                    if not isinstance(client, dict):
                        continue
                    name = str(client.get("name", "Client"))
                    seen = int(client.get("lastSeen", 0) or 0)
                    is_online = bool(client.get("online", True)) and not bool(client.get("forceOffline", False)) \
                        and seen > 0 and now - seen < online_window_ms
                    state = "ONLINE" if is_online else "OFFLINE"
                    if is_online:
                        total_online += 1

                    member = members.get(uid, {})
                    tap_state = "—"
                    if uid in target_ids and isinstance(member, dict):
                        member_state = str(member.get("state", "WAITING")).upper()
                        if member_state == "CLICKED":
                            tap_state = "BERHASIL"
                        elif member_state == "EXCLUDED":
                            tap_state = "OFFLINE • DIKELUARKAN"
                        else:
                            report = reports.get(uid, {})
                            if isinstance(report, dict) and str(report.get("status", "")).upper() == "FAILED":
                                tap_state = "GAGAL • COBA LAGI"
                            else:
                                tap_state = "MENUNGGU"

                    queue_state = str(member.get("state", "—")).upper() if isinstance(member, dict) else "—"
                    last_seen = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(seen / 1000)) if seen else "-"
                    rows.append((name, uid, state, tap_state, queue_state, last_seen))

                self.root.after(0, lambda: self._render_clients(
                    rows, len(clients), total_online, tap_success, tap_excluded,
                    tap_waiting, len(target_ids), batch_id, batch_status))
            except Exception as exc:
                err = str(exc)
                self.root.after(0, lambda err=err: self.status.config(text=f"Gagal memuat perangkat: {err}"))
            finally:
                self.root.after(0, lambda: setattr(self, "_refreshing", False))

        threading.Thread(target=work, daemon=True).start()

    def _render_clients(self, rows, total, total_online, tap_success,
                        tap_excluded, tap_waiting, target_count, batch_id, batch_status):
        for item in self.tree.get_children():
            self.tree.delete(item)
        for row in rows:
            self.tree.insert("", "end", values=row)

        if not batch_id:
            self.readiness_banner.config(text="ONE-TAP • Belum ada sesi pengiriman.", fg=WHITE)
        elif batch_status.upper() == "COMPLETED":
            self.readiness_banner.config(
                text=f"✅ ALL ONETAP COMPLETED • {tap_success} berhasil • {tap_excluded} offline dikeluarkan.",
                fg="#7CFC98")
        elif batch_status.upper() == "NO_ACTIVE_CLIENTS":
            self.readiness_banner.config(text="⚠️ Tidak ada Client aktif yang menyelesaikan One-Tap.", fg="#FF7777")
        else:
            self.readiness_banner.config(
                text=f"ONE-TAP • {tap_success}/{target_count} berhasil • {tap_excluded} offline dikeluarkan • {tap_waiting} menunggu",
                fg=WHITE)

        if batch_id and batch_status.upper() == "COMPLETED" and batch_id not in self.alerted_batches:
            self.alerted_batches.add(batch_id)
            self.root.bell()
            messagebox.showinfo(
                "TikLink • All OneTap Completed",
                f"Semua Client aktif telah menyelesaikan One-Tap.\n\nBerhasil: {tap_success}\nOffline dikeluarkan: {tap_excluded}")

        self.status.config(text=(f"Total {total} perangkat • Online {total_online} • Offline {total-total_online} "
                                 f"• Target {target_count} • Berhasil {tap_success} • Dikeluarkan {tap_excluded} • Menunggu {tap_waiting}"))

    def _offline_selected(self):
        selected = self.tree.selection()
        if not selected:
            messagebox.showinfo("Client", "Pilih satu perangkat pada daftar terlebih dahulu.")
            return
        values = self.tree.item(selected[0], "values")
        if not values or len(values) < 2:
            return
        name, uid = str(values[0]), str(values[1])
        message = (f"Perangkat {name} akan berhenti menerima perintah dan Floating One-Tap disembunyikan."
                   "\n\nBuka aplikasi Client lagi untuk mengaktifkannya kembali.")
        if not messagebox.askyesno("Offline-kan Client?", message):
            return

        def work():
            try:
                self.firebase.db_patch(f"clients/{uid}", {
                    "forceOffline": True,
                    "online": False,
                    "status": "OFFLINE",
                    "lastSeen": 0,
                    "offlineRequestedAt": int(time.time() * 1000)
                })
                self.root.after(0, lambda: self.status.config(text=f"{name} diminta OFFLINE."))
                self.root.after(0, self._refresh_clients)
            except Exception as exc:
                err = str(exc)
                self.root.after(0, lambda err=err: self.status.config(text=f"Gagal offline-kan Client: {err}"))

        threading.Thread(target=work, daemon=True).start()

    def _send_all(self):
        url = self.url_entry.get().strip()
        text = self.comment_entry.get("1.0", "end").strip()
        if not (url.startswith("https://www.tiktok.com/") or url.startswith("https://tiktok.com/")
                or url.startswith("https://vt.tiktok.com/") or url.startswith("https://m.tiktok.com/")):
            messagebox.showwarning("URL", "Masukkan URL TikTok HTTPS yang valid.")
            return
        if not text:
            messagebox.showwarning("Teks", "Isi teks terlebih dahulu.")
            return
        if self._sending:
            return
        if not self.clients:
            self.status.config(text="Daftar Client belum dimuat. Tekan REFRESH terlebih dahulu.")
            return

        now = int(time.time() * 1000)
        online_clients = {
            uid: client for uid, client in self.clients.items()
            if isinstance(client, dict) and bool(client.get("online", True))
            and not bool(client.get("forceOffline", False))
            and int(client.get("lastSeen", 0) or 0) > 0
            and now - int(client.get("lastSeen", 0) or 0) < 30000
        }
        if not online_clients:
            messagebox.showwarning("Client", "Tidak ada Client ONLINE. Client dianggap aktif jika heartbeat kurang dari 30 detik.")
            return
        if not messagebox.askyesno("Konfirmasi", f"Kirim perintah ke {len(online_clients)} Client ONLINE?\n\nAdmin hanya menerima satu pesan setelah semua target One-Tap atau Client offline dikeluarkan."):
            return

        self._sending = True
        self.send_button.config(state="disabled")
        self.status.config(text="Mengirim perintah ke Firebase...")
        self.readiness_banner.config(text="🟠 MENGIRIM PERINTAH • Menghubungi Firebase...", fg=WHITE)

        def work():
            try:
                previous = self.firebase.db_get("currentBatch") or {}
                if isinstance(previous, dict) and str(previous.get("status", "")).upper() == "RUNNING":
                    raise RuntimeError("Sesi sebelumnya masih berjalan. Tunggu semua One-Tap selesai atau Client offline dikeluarkan.")
                # Release unfinished commands created by the legacy 1.3.x queue.
                previous_id = str(previous.get("id", "")) if isinstance(previous, dict) else ""
                previous_targets = previous.get("targetIds", []) if isinstance(previous, dict) else []
                previous_members = previous.get("members", {}) if isinstance(previous, dict) else {}
                for old_uid in previous_targets or []:
                    old_member = previous_members.get(old_uid, {}) if isinstance(previous_members, dict) else {}
                    old_command_id = str(old_member.get("commandId", "")) if isinstance(old_member, dict) else ""
                    if not old_command_id:
                        old_queue = self.firebase.db_get(f"commands/{old_uid}") or {}
                        if isinstance(old_queue, dict):
                            for candidate_id, candidate in old_queue.items():
                                if isinstance(candidate, dict) and str(candidate.get("batchId", "")) == previous_id:
                                    old_command_id = candidate_id
                                    break
                    if old_command_id:
                        old_command = self.firebase.db_get(f"commands/{old_uid}/{old_command_id}") or {}
                        if isinstance(old_command, dict) and str(old_command.get("status", "")).upper() in ("PENDING", "OPENED"):
                            self.firebase.db_patch(f"commands/{old_uid}/{old_command_id}", {
                                "status": "EXCLUDED", "clickStatus": "EXCLUDED",
                                "excludedAt": int(time.time() * 1000)
                            })

                base_time = int(time.time() * 1000)
                batch_id = uuid.uuid4().hex
                target_ids = []
                members = {}
                for uid, client in online_clients.items():
                    command_id = uuid.uuid4().hex
                    target_ids.append(uid)
                    payload = {
                        "url": url,
                        "text": text,
                        "status": "PENDING",
                        "batchId": batch_id,
                        "commandId": command_id,
                        "createdAt": base_time + len(target_ids)
                    }
                    self.firebase.db_put(f"commands/{uid}/{command_id}", payload)
                    members[uid] = {"commandId": command_id, "state": "WAITING", "includedAt": base_time}

                batch = {
                    "id": batch_id,
                    "createdAt": base_time,
                    "url": url,
                    "targetCount": len(target_ids),
                    "targetIds": target_ids,
                    "members": members,
                    "status": "RUNNING"
                }
                self.firebase.db_put("currentBatch", batch)
                self.alerted_batches.discard(batch_id)
                self.root.after(0, lambda: self.status.config(
                    text=f"Berhasil: {len(target_ids)} Client ONLINE menerima perintah. Menunggu ALL ONETAP."))
                self.root.after(0, lambda: self.readiness_banner.config(
                    text=f"🟠 MENUNGGU AUTO ONE-TAP • {len(target_ids)} Client aktif. Satu tap dijalankan otomatis setelah TikTok terbuka.", fg=WHITE))
            except Exception as exc:
                err = str(exc)
                self.root.after(0, lambda err=err: self.status.config(text=f"Pengiriman gagal: {err}"))
                self.root.after(0, lambda err=err: self.readiness_banner.config(
                    text=f"🔴 PENGIRIMAN GAGAL\n{err}", fg="#FF7777"))
            finally:
                self._sending = False
                self.root.after(0, lambda: self.send_button.config(state="normal"))

        threading.Thread(target=work, daemon=True).start()


def main():
    root = tk.Tk()
    TikLinkAdmin(root)
    root.mainloop()


if __name__ == "__main__":
    main()
