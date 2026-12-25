cmake_minimum_required(VERSION 3.22.1)
project(myclash_bridge C)

set(GO_HEADER_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../build-go/${ANDROID_ABI}")
set(GO_SHARED_LIB "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libmyclash.so")

add_library(myclash_go SHARED IMPORTED)
set_target_properties(myclash_go PROPERTIES
    IMPORTED_LOCATION "${GO_SHARED_LIB}"
)

add_library(myclash_bridge SHARED bridge.c)

target_include_directories(myclash_bridge PRIVATE "${GO_HEADER_DIR}")

target_compile_options(myclash_bridge PRIVATE
    -O2
    -Wall
    -Wextra
    -fvisibility=hidden
)

# Enforce 16KB ELF segment alignment for Android 15+ (targetSdk 35) compatibility
target_link_options(myclash_bridge PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)

find_library(ANDROID_LOG_LIB log)

target_link_libraries(myclash_bridge
    myclash_go
    ${ANDROID_LOG_LIB}
)
