# libnupnative: Peanuts Native's importer (nximport/, MIT, github.com/igawa6/peanuts-native dm/peanuts/import) with a zstd
# writer added, and the zstd library (third_party/zstd, BSD, v1.6.0) for both its NCZ reader and that writer.
cmake_minimum_required(VERSION 3.22)
project(nupnative C)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

file(GLOB ZSTD_SOURCES
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party/zstd/common/*.c
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party/zstd/compress/*.c
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party/zstd/decompress/*.c)
set_source_files_properties(${ZSTD_SOURCES} PROPERTIES COMPILE_OPTIONS "-w;-O3")

set(NX ${CMAKE_CURRENT_SOURCE_DIR}/nximport)
add_library(nupnative SHARED
    ${NX}/nx_crypto.c ${NX}/nx_lz4.c ${NX}/nx_nca.c ${NX}/nx_ncz.c ${NX}/nx_verify.c ${NX}/nx_icon.c
    ${NX}/nx_zip.c ${NX}/nx_direct.c ${NX}/nximport.c ${NX}/nx_basemap.c
    ${CMAKE_CURRENT_SOURCE_DIR}/nup_jni.c
    ${ZSTD_SOURCES})
target_include_directories(nupnative PRIVATE ${NX} ${CMAKE_CURRENT_SOURCE_DIR}/third_party/zstd)
target_compile_definitions(nupnative PRIVATE ZSTD_MULTITHREAD ZSTD_DISABLE_ASM _FILE_OFFSET_BITS=64)
target_compile_options(nupnative PRIVATE -O2 -fvisibility=hidden -Wno-unused-parameter)
target_link_options(nupnative PRIVATE -Wl,--no-undefined -Wl,-z,max-page-size=16384)
if(ANDROID)
  target_link_libraries(nupnative PRIVATE log z)
else()
  target_link_libraries(nupnative PRIVATE z pthread m)
endif()
