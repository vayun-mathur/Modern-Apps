#
# MA Smart Water Bottle — Open-Hardware IP67 Smart Lid Firmware
# Target: u-blox ANNA-B402-00B (nRF52833) / Insight SiP ISP1807 (nRF52840)
#
# Build:
#   west build -b nrf52833dk/nrf52833 firmware/ma-bottle
#
cmake_minimum_required(VERSION 3.20.0)

find_package(Zephyr REQUIRED HINTS $ENV{ZEPHYR_BASE})
project(ma_bottle)

target_sources(app PRIVATE
  src/main.c
  src/tof_sensor.c
  src/bottle_store.c
  src/bottle_ble.c
)

if(CONFIG_MA_BOTTLE_VL53L8CX_ULD)
  target_include_directories(app PRIVATE
    third_party/vl53l8cx_uld/inc
  )
  target_sources(app PRIVATE
    third_party/vl53l8cx_uld/src/vl53l8cx_api.c
  )
endif()
