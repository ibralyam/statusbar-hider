#!/system/bin/sh
SELF="$0"
MODE="${1:-table}"
OUT=/data/local/tmp/probe_result.txt
PKG=io.github.ibralyam.sbhider

pkg_of() {
  sed -n 's/.* u[0-9]* \([A-Za-z0-9_.]*\)\/.*/\1/p' | head -1
}

p_policy_write() {
  orig=$(settings get global policy_control 2>/dev/null)
  settings put global policy_control "immersive.status=sbh.probe.none" >/dev/null 2>&1
  rc=$?
  back=$(settings get global policy_control 2>/dev/null)
  if [ -z "$orig" ] || [ "$orig" = null ]; then
    settings delete global policy_control >/dev/null 2>&1
  else
    settings put global policy_control "$orig" >/dev/null 2>&1
  fi
  if [ "$rc" = 0 ] && [ "$back" = "immersive.status=sbh.probe.none" ]; then
    echo "stored"
  elif [ "$rc" = 0 ]; then
    echo "ignored"
  else
    echo "denied"
  fi
}

p_secure_write() {
  settings put secure sbh_probe 1 >/dev/null 2>&1
  rc=$?
  settings delete secure sbh_probe >/dev/null 2>&1
  [ "$rc" = 0 ] && echo "allowed" || echo "denied"
}

p_cmd_statusbar() {
  if cmd -l 2>/dev/null | grep -qx statusbar; then
    cmd statusbar help 2>&1 | sed -n 's/^ *\([a-z][a-z-]*\).*/\1/p' | head -8 | tr '\n' ' '
    echo
  else
    echo "absent"
  fi
}

p_wm_overscan() {
  n=$(wm help 2>&1 | grep -c overscan)
  [ "$n" -gt 0 ] && echo "listed" || echo "absent"
}

p_fg_activity() {
  v=$(dumpsys activity activities 2>/dev/null | grep -E 'topResumedActivity|mResumedActivity' | pkg_of)
  [ -n "$v" ] && echo "$v" || echo "none"
}

p_fg_window() {
  v=$(dumpsys window 2>/dev/null | grep mCurrentFocus | pkg_of)
  [ -n "$v" ] && echo "$v" || echo "none"
}

p_usagestats() {
  o=$(dumpsys usagestats 2>&1 | head -c 400)
  if [ -z "$o" ]; then
    echo "empty"
  elif echo "$o" | grep -qi 'denied\|permission'; then
    echo "denied"
  else
    echo "readable"
  fi
}

p_dump_perm() {
  dumpsys package "$PKG" >/dev/null 2>&1 && echo "allowed" || echo "denied"
}

raw() {
  echo "uid|$(id -u)"
  echo "policy_control write|$(p_policy_write)"
  echo "settings secure write|$(p_secure_write)"
  echo "cmd statusbar|$(p_cmd_statusbar)"
  echo "wm overscan|$(p_wm_overscan)"
  echo "foreground dumpsys activity|$(p_fg_activity)"
  echo "foreground dumpsys window|$(p_fg_window)"
  echo "usagestats dump|$(p_usagestats)"
  echo "dumpsys package|$(p_dump_perm)"
}

if [ "$MODE" = raw ]; then
  raw
  exit 0
fi

A=/data/local/tmp/probe_a.$$
B=/data/local/tmp/probe_b.$$
raw > "$A"
HAS_SU=no
if su -c 'id -u' 2>/dev/null | grep -qx 0; then
  HAS_SU=yes
  su -c "sh $SELF raw" > "$B" 2>/dev/null
fi

{
  echo "Android $(getprop ro.build.version.release) API $(getprop ro.build.version.sdk) $(getprop ro.product.model)"
  echo "su $HAS_SU"
  echo
  printf '%-30s %-28s %s\n' PROBE "SHELL" "SU"
  printf '%-30s %-28s %s\n' ------------------------------ ---------------------------- ----------------------------
  while IFS='|' read -r key val; do
    other="-"
    if [ "$HAS_SU" = yes ]; then
      other=$(grep -F "$key|" "$B" | head -1 | cut -d'|' -f2-)
      [ -z "$other" ] && other="-"
    fi
    printf '%-30s %-28s %s\n' "$key" "$val" "$other"
  done < "$A"
} | tee "$OUT"

rm -f "$A" "$B"
echo
echo "saved $OUT"
