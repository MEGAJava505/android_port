cmake_minimum_required(VERSION 3.22.1)

project(android_port_wine_display_probe LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "The Wine display profile is currently defined only for arm64-v8a")
endif()

add_library(wine_display_probe SHARED
    wine_display_probe_jni.cpp
    wine_ahb_presenter_jni.cpp)
target_compile_definitions(wine_display_probe PRIVATE VK_USE_PLATFORM_ANDROID_KHR)
target_compile_options(wine_display_probe PRIVATE
    -Wall
    -Wextra
    -Werror
    -fvisibility=hidden)
target_link_libraries(wine_display_probe PRIVATE android dl EGL GLESv2)
target_link_options(wine_display_probe PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384")
