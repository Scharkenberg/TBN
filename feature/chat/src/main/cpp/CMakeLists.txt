cmake_minimum_required(VERSION 3.22)
project(tbmp3 C)

# LAME's encoder only (no decoder, no frontend), compiled without autoconf: the defines below are what config.h would provide.
set(LAME ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../third_party/lame)
file(GLOB LAME_SOURCES ${LAME}/libmp3lame/*.c)
list(FILTER LAME_SOURCES EXCLUDE REGEX ".*/mpglib_interface\\.c$")

add_library(tbmp3 SHARED mp3.c ${LAME_SOURCES})
target_include_directories(tbmp3 PRIVATE ${LAME}/include ${LAME}/libmp3lame)
target_compile_definitions(tbmp3 PRIVATE STDC_HEADERS HAVE_STDINT_H HAVE_ERRNO_H HAVE_FCNTL_H ieee754_float32_t=float)
# Optimised, LAME's own warnings silenced, every symbol hidden except the JNI entry points, unused code dropped at link time.
target_compile_options(tbmp3 PRIVATE -O2 -w -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(tbmp3 PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
target_link_libraries(tbmp3 PRIVATE m)
