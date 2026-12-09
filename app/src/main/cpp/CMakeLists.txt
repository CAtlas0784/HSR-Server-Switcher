cmake_minimum_required(VERSION 3.22.1)
project(hsrswitcher LANGUAGES CXX)

add_library(
    hsrswitcher
    SHARED
    hsrswitcher.cpp
)

find_library(log-lib log)

target_link_libraries(
    hsrswitcher
    ${log-lib}
)
