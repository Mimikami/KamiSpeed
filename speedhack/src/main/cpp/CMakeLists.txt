cmake_minimum_required(VERSION 3.22.1)
project(speedhack C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

find_package(bytehook REQUIRED CONFIG)

add_library(speedhack SHARED
        speedhack.c)

target_link_libraries(speedhack PRIVATE
        bytehook::bytehook
        log
        dl)

target_compile_options(speedhack PRIVATE
        -Wall
        -Wextra
        -Wno-unused-parameter
        -O2
        -fvisibility=hidden
        -fno-exceptions
        -ffunction-sections
        -fdata-sections)

target_link_options(speedhack PRIVATE
        -Wl,--gc-sections
        -Wl,-z,max-page-size=16384)
