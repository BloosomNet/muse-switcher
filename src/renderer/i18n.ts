import type { LanguageMode } from "../shared/types";

const LANG_STORAGE_KEY = "muse_switcher_language_v1";

export type ResolvedLang = "id-ID" | "en-US";

export function loadLanguagePref(): LanguageMode {
  try {
    const raw = localStorage.getItem(LANG_STORAGE_KEY);
    if (raw === "zh-CN") return "id-ID";
    if (raw === "id-ID" || raw === "en-US" || raw === "auto") return raw;
  } catch {
    // ignore
  }
  return "auto";
}

export function saveLanguagePref(mode: LanguageMode): void {
  try {
    localStorage.setItem(LANG_STORAGE_KEY, mode);
  } catch {
    // ignore
  }
}

export function resolveLang(pref?: LanguageMode): ResolvedLang {
  const mode = pref ?? loadLanguagePref();
  if (mode === "id-ID" || mode === "en-US") return mode;
  const nav = (typeof navigator !== "undefined" ? navigator.language : "id-ID") || "id-ID";
  return nav.toLowerCase().startsWith("en") ? "en-US" : "id-ID";
}

const DICT = {
  "id-ID": {
    navAccounts: "Ruang kerja",
    navGroups: "Obrolan grup",
    navSkills: "Skill & plugin",
    addAccount: "Tambah akun",
    newGroup: "Grup baru",
    newSkill: "Skill baru",
    installPlugin: "Pasang plugin",
    backWorkspace: "Kembali ke ruang kerja",
    pendingApprovalCount: "Menunggu konfirmasi",
    updating: "Memperbarui",
    updatePrefix: "Pembaruan",
    miniModeTitle: "Jendela mini pendamping (⌘M)",
    miniExpand: "Pulihkan jendela penuh",
    tasksTitle: "Papan tugas terjadwal multi-akun",
    tasksEmpty: "Belum ada tugas terjadwal/berkala terdeteksi di akun yang siap. Buka akun Muse yang punya tugas terjadwal, lalu klik muat ulang.",
    tasksRefresh: "Pindai ulang",
    tasksOpenAccount: "Buka akun ini",
    cmdPlaceholder: "Masukkan perintah, nama akun, atau prompt cepat… (Esc untuk tutup)",
    cmdTitle: "Palet perintah cepat",
    cmdEmpty: "Tidak ada perintah atau akun yang cocok",
    cmdSectionAccounts: "Ganti akun",
    cmdSectionActions: "Tindakan cepat",
    cmdSectionPrompts: "Prompt cepat",
    cmdMiniToggle: "Tampilkan/sembunyikan jendela mini pendamping",
    cmdTasksOpen: "Buka papan tugas terjadwal multi-akun",
    cmdBestQuota: "Beralih ke akun kuota terbanyak",
    cmdHandoff: "Lanjut chat dengan konteks di akun lain",
    cmdRelay: "Buka Relay HP (Muse Relay)",
    cmdTheme: "Ganti tema terang / gelap",
    cmdLang: "Ganti bahasa antarmuka (ID / EN)",
    cmdLock: "Kunci aplikasi sekarang",
    cmdZoomIn: "Perbesar halaman Muse saat ini (⌘+)",
    cmdZoomOut: "Perkecil halaman Muse saat ini (⌘-)",
    cmdZoomReset: "Reset zoom halaman Muse saat ini (⌘0)",
    settingsTitle: "Pengaturan & pembaruan",
    settingsLangTitle: "Bahasa antarmuka",
    settingsLangDesc: "Default mengikuti bahasa sistem; bisa ganti Indonesia/Inggris secara langsung.",
    settingsLangAuto: "Ikuti sistem",
    settingsThemeTitle: "Tema antarmuka",
    settingsThemeDesc: "Ikuti tampilan sistem atau tetapkan tema terang / gelap manual.",
    settingsThemeAuto: "Ikuti sistem",
    settingsThemeLight: "Mode terang",
    settingsThemeDark: "Mode gelap",
    settingsPinTitle: "Kunci privasi aplikasi (PIN)",
    settingsPinDesc: "Atur PIN 4–8 digit; kunci layar sekali klik saat meninggalkan komputer untuk melindungi ruang kerja multi-akun.",
    settingsPinSet: "Atur PIN",
    settingsPinChange: "Ubah PIN",
    settingsPinClear: "Matikan kunci layar",
    settingsPinLockNow: "Kunci layar sekarang",
    lockHeading: "Muse Switcher terkunci",
    lockSub: "Masukkan PIN privasi untuk lanjut",
    lockPlaceholder: "Masukkan PIN…",
    lockUnlock: "Buka kunci",
    lockWrong: "PIN salah, coba lagi",
    groupIsolateMem: "Isolasi memori chat utama",
    groupIsolateMemTip: "Saat mengirim pesan grup, otomatis tambahkan pernyataan anti-pencemaran memori agar diskusi grup tidak memengaruhi memori utama harian tiap akun",
    capHubTitle: "Sinkron kemampuan antar-akun (Skill & MCP)",
    capHubDesc: "Audit Skill kustom dan MCP/Connector yang terpasang di akun Muse saat ini, lalu sinkronkan sekaligus ke akun lain (tidak pernah membaca kunci atau kredensial apa pun).",
    capStepAudit: "1. Kirim perintah audit ke akun ini",
    capStepRead: "2. Baca balasan & simpan",
    capStepPaste: "Tempel JSON manual",
    capBatchSync: "Sinkronkan sekaligus ke akun terpilih",
    capSyncSelected: "Target sinkron terpilih:",
    capEmpty: "Pustaka kemampuan bersama masih kosong. Klik \"1. Kirim perintah audit ke akun ini\" dulu, tunggu Muse selesai membalas, lalu klik \"2. Baca balasan & simpan\".",
    capDelete: "Lepas",
    capSyncedTag: "Tersinkron",
  },
  "en-US": {
    navAccounts: "Workspace",
    navGroups: "Group Chat",
    navSkills: "Skills & Plugins",
    addAccount: "Add Account",
    newGroup: "New Group",
    newSkill: "New Skill",
    installPlugin: "Install Plugin",
    backWorkspace: "Back to Workspace",
    pendingApprovalCount: "Pending",
    updating: "Updating",
    updatePrefix: "Update",
    miniModeTitle: "Mini Companion Window (⌘M)",
    miniExpand: "Restore Full Window",
    tasksTitle: "Scheduled Tasks Board",
    tasksEmpty: "No scheduled or recurring tasks detected across warm accounts. Open an account with scheduled tasks and rescan.",
    tasksRefresh: "Rescan",
    tasksOpenAccount: "Open",
    cmdPlaceholder: "Search accounts, commands, or prompts… (Esc to close)",
    cmdTitle: "Command Palette",
    cmdEmpty: "No matching accounts or commands",
    cmdSectionAccounts: "Switch Account",
    cmdSectionActions: "Quick Actions",
    cmdSectionPrompts: "Quick Prompts",
    cmdMiniToggle: "Toggle Mini Companion Window",
    cmdTasksOpen: "Open Scheduled Tasks Board",
    cmdBestQuota: "Switch to Best Quota Account",
    cmdHandoff: "Continue Conversation on Best Account",
    cmdRelay: "Open Mobile Relay Pairing",
    cmdTheme: "Toggle Light / Dark Theme",
    cmdLang: "Switch UI Language (ID / EN)",
    cmdLock: "Lock App Now",
    cmdZoomIn: "Zoom In Active Muse Page (⌘+)",
    cmdZoomOut: "Zoom Out Active Muse Page (⌘-)",
    cmdZoomReset: "Reset Active Muse Zoom (⌘0)",
    settingsTitle: "Preferences & Updates",
    settingsLangTitle: "Interface Language",
    settingsLangDesc: "Follows OS locale by default; switches between Indonesian and English immediately.",
    settingsLangAuto: "Auto (System)",
    settingsThemeTitle: "Appearance Theme",
    settingsThemeDesc: "Follow system appearance or pin Light / Dark mode.",
    settingsThemeAuto: "Auto (System)",
    settingsThemeLight: "Light",
    settingsThemeDark: "Dark",
    settingsPinTitle: "Privacy PIN Lock",
    settingsPinDesc: "Set a 4–8 digit PIN to lock your multi-account workspace with one click.",
    settingsPinSet: "Set PIN",
    settingsPinChange: "Change PIN",
    settingsPinClear: "Disable Lock",
    settingsPinLockNow: "Lock Now",
    lockHeading: "Muse Switcher Locked",
    lockSub: "Enter your privacy PIN to continue",
    lockPlaceholder: "Enter PIN…",
    lockUnlock: "Unlock",
    lockWrong: "Incorrect PIN, please try again",
    groupIsolateMem: "Isolate Main Memory",
    groupIsolateMemTip: "Prepends a memory-isolation notice to group prompts so group discussions don't pollute each account's main chat memory",
    capHubTitle: "Cross-Account Skill & MCP Sync",
    capHubDesc: "Audit custom Skills and MCP/Connectors installed in the active Muse account, then batch-sync them to other accounts (never reads secrets or tokens).",
    capStepAudit: "1. Send Audit Prompt",
    capStepRead: "2. Import Latest Reply",
    capStepPaste: "Paste JSON",
    capBatchSync: "Batch Sync to Target Account",
    capSyncSelected: "Target account:",
    capEmpty: "No shared capabilities yet. Click '1. Send Audit Prompt', wait for Muse to reply, then click '2. Import Latest Reply'.",
    capDelete: "Remove",
    capSyncedTag: "Synced",
  },
} as const;

export type I18nKey = keyof (typeof DICT)["id-ID"];

export function t(key: I18nKey, pref?: LanguageMode): string {
  const lang = resolveLang(pref);
  return DICT[lang][key] ?? DICT["id-ID"][key];
}
