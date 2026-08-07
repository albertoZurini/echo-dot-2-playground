#!/system/bin/sh
# Native OS script to test LEDs and Buttons on Echo Dot 2nd Gen (biscuit)

echo "Stopping conflicting native services..."
stop
setprop ctl.stop ledcontroller

LED_CURRENT="/sys/devices/soc/11007000.i2c/i2c-0/0-003f/led_current"
LED_FRAME="/sys/devices/soc/11007000.i2c/i2c-0/0-003f/frame"

echo "Initializing LEDs..."
echo -n "0" > "$LED_CURRENT"

clear_leds() {
    echo -n "000000000000000000000000000000000000000000000000000000000000000000000000" > "$LED_FRAME"
}

# Circle animation logic based on EchoGo
circle_anim() {
    COLOR=$1
    # Do 3 full rotations
    for rot in 1 2 3; do
        for i in 0 1 2 3 4 5 6 7 8 9 10 11; do
            FRAME=""
            for j in 0 1 2 3 4 5 6 7 8 9 10 11; do
                if [ "$i" -eq "$j" ]; then
                    FRAME="${FRAME}${COLOR}"
                else
                    FRAME="${FRAME}000000"
                fi
            done
            echo -n "$FRAME" > "$LED_FRAME"
            sleep 0.1
        done
    done
    clear_leds
}

clear_leds

echo "=========================================================="
echo "Waiting for button presses to trigger animations..."
echo " - Action Button: RED Circle"
echo " - Vol+ Button:   GREEN Circle"
echo " - Vol- Button:   BLUE Circle"
echo " - Mute Button:   WHITE Circle"
echo "Press Ctrl+C to exit."
echo "=========================================================="

while true; do
    # Read one event and exit to avoid pipe buffering block
    event=$(getevent -lqc 1)
    
    # Only act on DOWN events to avoid double trigger when releasing
    case "$event" in
        *"KEY_HELP"*"DOWN"*)
            echo "Action button pressed!"
            circle_anim "FF0000"
            ;;
        *"KEY_VOLUMEUP"*"DOWN"*)
            echo "Volume Up pressed!"
            circle_anim "00FF00"
            ;;
        *"KEY_VOLUMEDOWN"*"DOWN"*)
            echo "Volume Down pressed!"
            circle_anim "0000FF"
            ;;
        *"KEY_MUTE"*"DOWN"*)
            echo "Mute button pressed!"
            circle_anim "FFFFFF"
            ;;
    esac
done
