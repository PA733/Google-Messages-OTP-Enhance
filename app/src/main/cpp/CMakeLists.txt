cmake_minimum_required(VERSION 3.28)
project(otphook LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(LSPLANT_BUILD_SHARED OFF CACHE BOOL "" FORCE)
set(DEX_BUILDER_BUILD_SHARED OFF CACHE BOOL "" FORCE)

set(THIRD_PARTY_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party")
set(XDL_CPP_DIR "${THIRD_PARTY_DIR}/xdl/cpp")

add_subdirectory("${THIRD_PARTY_DIR}/lsplant" lsplant_build EXCLUDE_FROM_ALL)

find_package(dobby REQUIRED CONFIG)

add_library(otphook SHARED
        otphook.cpp
        xdl_prefix.c
        "${XDL_CPP_DIR}/xdl_iterate.c"
        "${XDL_CPP_DIR}/xdl_linker.c"
        "${XDL_CPP_DIR}/xdl_lzma.c"
        "${XDL_CPP_DIR}/xdl_util.c")

set_target_properties(otphook PROPERTIES CXX_SCAN_FOR_MODULES ON)

target_include_directories(otphook PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}"
        "${XDL_CPP_DIR}"
        "${XDL_CPP_DIR}/include")

target_compile_options(otphook PRIVATE
        -fvisibility=hidden
        -ffunction-sections
        -fdata-sections)

target_link_options(otphook PRIVATE
        -Wl,-z,max-page-size=16384
        -Wl,--gc-sections
        -Wl,--exclude-libs,ALL)

target_link_libraries(otphook PRIVATE
        lsplant_static
        dobby::dobby
        log)
