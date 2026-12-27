cmake_minimum_required(VERSION 3.22.1)
project(mp3enc C)

set(LAME_DIR ${CMAKE_CURRENT_SOURCE_DIR}/lame)

file(GLOB LAME_SRC ${LAME_DIR}/*.c ${LAME_DIR}/mpglib/*.c)

add_library(mp3enc SHARED mp3_jni.c ${LAME_SRC})

target_include_directories(mp3enc PRIVATE ${LAME_DIR} ${LAME_DIR}/include ${LAME_DIR}/mpglib)
target_compile_definitions(mp3enc PRIVATE HAVE_CONFIG_H)
target_compile_options(mp3enc PRIVATE -O2)
target_link_libraries(mp3enc PRIVATE log)
