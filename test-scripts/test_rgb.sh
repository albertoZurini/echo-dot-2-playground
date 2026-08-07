#!/system/bin/sh

# Stop conflicting services
stop
setprop ctl.stop ledcontroller

LED_CURRENT="/sys/devices/soc/11007000.i2c/i2c-0/0-003f/led_current"
LED_FRAME="/sys/devices/soc/11007000.i2c/i2c-0/0-003f/frame"

echo "Initializing LEDs..."
echo -n "0" > "$LED_CURRENT"

RED="FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000"
GREEN="00FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF00"
BLUE="0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF0000FF"
OFF="000000000000000000000000000000000000000000000000000000000000000000000000"

echo "Starting RGB cycle test (press Ctrl+C to cancel)..."

while true; do
    echo "RED"
    echo -n "$RED" > "$LED_FRAME"
    sleep 1
    
    echo "GREEN"
    echo -n "$GREEN" > "$LED_FRAME"
    sleep 1
    
    echo "BLUE"
    echo -n "$BLUE" > "$LED_FRAME"
    sleep 1
    
    echo "OFF"
    echo -n "$OFF" > "$LED_FRAME"
    sleep 1
done
