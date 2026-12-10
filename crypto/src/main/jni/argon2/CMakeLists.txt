cmake_minimum_required(VERSION 3.4.1)

set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -std=c89 -pthread")

include_directories(include/)
include_directories(src/)

add_library(
    argon2 SHARED
    src/argon2.c
    src/core.c
    src/encoding.c
    src/ref.c
    src/thread.c
    src/blake2/blake2b.c
    argon2_jni.c
)

target_link_options(argon2 PRIVATE "-Wl,-z,max-page-size=16384")

# Debug builds compile C with -O0, which makes the Argon2 key derivation several times
# slower (seconds per unlock). Compile options come after CMAKE_C_FLAGS_DEBUG on the
# command line, so this -O3 wins. Applies to debug and release alike.
target_compile_options(argon2 PRIVATE -O3)
