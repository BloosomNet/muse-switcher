import assert from "node:assert/strict";
import test from "node:test";
import { translateZhToEn } from "../src/renderer/i18n-dom";

test("translateZhToEn translates core Settings, Sidebar, and dynamic quota strings", () => {
  assert.equal(translateZhToEn("Pembaruan perangkat lunak & upgrade otomatis"), "Software Updates");
  assert.equal(translateZhToEn("Periksa pembaruan"), "Check for Updates");
  assert.equal(translateZhToEn("Umum & jaga aktif"), "General & Memory");
  assert.equal(translateZhToEn("Bebaskan memori"), "Free RAM");
  assert.equal(translateZhToEn("Sisa 77 hari"), "77d left");
  assert.equal(translateZhToEn("Terpakai 100%"), "100% used");
  assert.equal(translateZhToEn("3 akun · 2 sudah dipanaskan"), "3 accounts · 2 warm");
  assert.equal(translateZhToEn("Memori 2 kontainer latar dibebaskan"), "Freed 2 background WebView(s)");
  // Never corrupt user names or already-English text
  assert.equal(translateZhToEn("Jenny"), "Jenny");
  assert.equal(translateZhToEn("Muse Switcher"), "Muse Switcher");
});
