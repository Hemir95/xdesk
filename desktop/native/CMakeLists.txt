cmake_minimum_required(VERSION 3.22)
project(xdesk_media C)
set(ML ${CMAKE_CURRENT_SOURCE_DIR}/../../moonlight/src/main/cpp)
set(OPUS_INSTALL_PKG_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
set(OPUS_INSTALL_CMAKE_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
add_subdirectory(${ML}/opus opus)
add_library(xdmedia STATIC ${ML}/receiver.c ${ML}/common/RtpVideoQueue.c
  ${ML}/nanors/rs.c ${ML}/nanors/deps/obl/oblas_common.c ${ML}/nanors/deps/obl/oblas_lite.c)
target_include_directories(xdmedia PRIVATE ${ML}/common ${ML}/nanors ${ML}/nanors/deps ${ML}/nanors/deps/obl)
