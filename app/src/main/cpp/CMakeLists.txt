cmake_minimum_required(VERSION 3.22.1)
project(duogguf C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# 以子目录方式引入 llama.cpp。作为子目录时 LLAMA_STANDALONE=OFF，
# 默认仅构建 libllama 共享库；这里再显式关掉所有附加产物，确保只产出推理核心库。
set(LLAMA_BUILD_TESTS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES  OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP       OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_POCS      OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL         OFF CACHE BOOL "" FORCE)
set(LLAMA_LLGUIDANCE      OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS     ON  CACHE BOOL "" FORCE)

add_subdirectory(llama)

# Eta Duo 的 JNI 桥接：libduogguf，链接 libllama 与 Android log。
add_library(duogguf SHARED duogguf.cpp)
target_include_directories(duogguf PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/llama/include)
target_link_libraries(duogguf llama log)

# Eta Duo 的 safetensors 直跑引擎（自研 Llama 前向，免转换端上即跑）：
# libsafetensors = 引擎核心 + JNI 桥，链接 Android log。
add_library(safetensors SHARED
    safetensors/safetensors_engine.cpp
    safetensors/safetensors_jni.cpp)
target_include_directories(safetensors PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/safetensors
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty)
target_link_libraries(safetensors log)
