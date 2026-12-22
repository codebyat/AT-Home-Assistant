#!/system/bin/sh
# what the Echo's mute (privacy) button is: its driver's files, device tree, and how Android sees it
d=/sys/devices/platform/gpio-privacy
ls -la $d/
for f in $d/*; do [ -f "$f" ] && echo "$f: $(head -c 80 "$f" 2>&1)"; done
echo "--- device tree"
ls /sys/firmware/devicetree/base/gpio-privacy/
for f in /sys/firmware/devicetree/base/gpio-privacy/*; do [ -f "$f" ] && echo "$f: $(cat "$f" | tr -d '\0' | head -c 60)"; done
echo "--- input"
dumpsys input | grep -iE -A3 'privacy' | head -30
