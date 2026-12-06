SKIPUNZIP=0

ui_print "****************************************"
ui_print " Lawnchair-Root Quickstep (Android 17)  "
ui_print "****************************************"

if [ "$API" -lt 35 ]; then
  abort "! Requires Android 15+ (API 35+). Detected API=$API"
fi

ui_print "- Target package: app.lawnchair.nightly"
ui_print "- Mount target:   /system_ext/priv-app/LawnchairRoot"
ui_print "- Overlay target: android:string/config_recentsComponentName"
ui_print "- Stock NexusLauncherRelease is left untouched for safe rollback."

set_perm_recursive "$MODPATH" 0 0 0755 0644

ui_print "- Done! Reboot to activate Quickstep & RRO."
ui_print "- Recovery tip: Disable this module in KernelSU/Magisk or boot Safe Mode to revert."
