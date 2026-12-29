# Regression check for v1.4 crash-on-open: applyLanguageUi() is called from
# buildUi() before micSub exists, so it must null-guard every view it touches;
# the floating switch must be initialised before its listener is attached.
import pathlib, sys
src = pathlib.Path("app/src/main/java/com/avan/tinyasrfa/MainActivity.java").read_text()
body = src[src.index("private void applyLanguageUi()"):src.index("private String placeholder()")]
for view in ("langValue", "result", "micSub"):
    assert f"if ({view} != null)" in body, f"applyLanguageUi must null-guard {view}"
init = src.index("floatingSwitch.setChecked(Prefs.floatingOn")
listener = src.index("floatingSwitch.setOnCheckedChangeListener")
assert init < listener, "switch state must be set before listener attached"
assert "buildSafeMode" in src, "safe-mode fallback missing"
print("StartupOrderCheck: OK")

# v1.5: no Last crash row in Settings, T1 logo row, app-language picker,
# 50% lower half, Dot A status icon, version strings.
assert "crashRow" not in src, "Last crash row must be gone from Settings"
assert "DotAView(this, true)" in src, "T1 transparent logo row missing"
assert "showAppLanguagePicker" in src, "app language picker missing"
assert "dp(39)" in src, "50% mic (39dp) missing"
overlay = pathlib.Path("app/src/main/java/com/avan/tinyasrfa/OverlayService.java").read_text()
assert "R.drawable.ic_stat_dot_a" in overlay, "Dot A status icon missing"
assert "ic_btn_speak_now" not in overlay, "old mic status icon still used"
contact = pathlib.Path("app/src/main/java/com/avan/tinyasrfa/ContactActivity.java").read_text()
assert "1.6" in contact and "AvanAva 1.5" not in contact, "contact version must be 1.6"
strings = pathlib.Path("app/src/main/java/com/avan/tinyasrfa/L.java").read_text()
assert "Version 1.6" in strings, "settings footer version missing"
# every L.s key used in sources exists in L.java
import re
defined = set(re.findall(r'put\("([a-z_]+)"', strings))
for f in pathlib.Path("app/src/main/java/com/avan/tinyasrfa").glob("*.java"):
    for key in re.findall(r'L\.s\([^,]+,\s*"([a-z_]+)"\)', f.read_text()):
        assert key in defined, f"{f.name}: missing L key {key}"
print("StartupOrderCheck v1.5: OK")

# v1.6 universal + stability
assert "onSlowCpu" in overlay, "slow-CPU fallback missing"
assert "onConfigurationChanged" in overlay, "rotation reclamp missing"
engine = pathlib.Path("app/src/main/java/com/avan/tinyasrfa/AsrEngine.java").read_text()
assert "slow CPU" in engine and "Not enough storage" in engine
print("StartupOrderCheck v1.6: OK")
