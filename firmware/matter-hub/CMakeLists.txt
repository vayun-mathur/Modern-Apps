cmake_minimum_required(VERSION 3.20.0)

find_package(Zephyr REQUIRED HINTS $ENV{ZEPHYR_BASE})
project(ma_matter_hub)

target_sources(app PRIVATE
    src/main.c
    src/hub_store.c
    src/hub_ble.c
    src/hub_matter.c
    src/hub_server.c
)

target_include_directories(app PRIVATE src)
