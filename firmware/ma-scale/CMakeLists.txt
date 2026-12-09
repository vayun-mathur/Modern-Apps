#
# MA BIA Smart Scale firmware (Nordic nRF52840 + TI AFE4300).
#
# Build:
#   west build -b nrf52840dk/nrf52840 firmware/ma-scale
# See README.md for wiring, calibration, and flashing instructions.
#
cmake_minimum_required(VERSION 3.20.0)

find_package(Zephyr REQUIRED HINTS $ENV{ZEPHYR_BASE})
project(ma_scale)

target_sources(app PRIVATE
  src/main.c
  src/afe4300.c
  src/scale_store.c
  src/scale_ble.c
)
