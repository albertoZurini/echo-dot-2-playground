#!/system/bin/sh
# soft-debloat.sh
# Stops the Android Java framework and Amazon services, leaving only the native 
# OS layer running (useful for running our own test scripts without interference).

echo "Stopping Android Java framework (zygote, system_server, Amazon apps)..."
stop

echo "Stopping native ledcontroller to free up I2C LED access..."
setprop ctl.stop ledcontroller

echo "Soft debloat complete. The device is now ready for native scripts."
