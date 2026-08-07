#!/bin/bash

# Connect Echo Dot to Wi-Fi via ADB by injecting directly into wpa_supplicant

if [ "$#" -ne 2 ]; then
    echo "Usage: $0 <SSID> <PASSWORD>"
    echo "Example: $0 \"My Network\" \"my_password123\""
    exit 1
fi

SSID="$1"
PASSWORD="$2"

echo "Connecting Echo Dot to SSID: $SSID"

# Create a temporary config block
TMP_CONF="/tmp/wifi_add.conf"
cat <<EOF > "$TMP_CONF"

network={
    ssid="$SSID"
    psk="$PASSWORD"
    key_mgmt=WPA-PSK
}
EOF

# Push and append to wpa_supplicant.conf
echo "Injecting configuration..."
adb push "$TMP_CONF" /data/local/tmp/wifi_add.conf
adb shell "su -c 'cat /data/local/tmp/wifi_add.conf >> /data/misc/wifi/wpa_supplicant.conf'"
rm "$TMP_CONF"

# Restart the wpa_supplicant service to apply changes
echo "Restarting Wi-Fi service..."
adb shell "su -c 'setprop ctl.restart wpa_supplicant'"
sleep 2

# Ensure wifi is enabled at the Android framework layer
adb shell "svc wifi enable"
sleep 3

echo "Requesting DHCP lease..."
adb shell "dhcpcd -B wlan0"
sleep 2

echo "Connection sequence complete. Verifying connection..."
adb shell "ip addr show wlan0"
