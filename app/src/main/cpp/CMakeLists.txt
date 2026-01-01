cmake_minimum_required(VERSION 3.22.1)

project(llm)

# ===== Configure llama.cpp build options =====
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(LLAMA_METAL OFF CACHE BOOL "" FORCE)
set(LLAMA_CUDA OFF CACHE BOOL "" FORCE)

# Build llama.cpp
add_subdirectory(llama.cpp)

# Add our source files
add_library(
        llm
        SHARED
        native-lib.cpp
        phi3_model_loader.cpp
        phi3_inference.cpp
        phi3_prompt_formatter.cpp
        phi3_optimizer.cpp
)

# Find log library
find_library(log-lib log)

# Include directories for llama.cpp headers
target_include_directories(llm PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/include
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/ggml/include
)

# Compiler flags for optimization
target_compile_options(llm PRIVATE
        -O3
        -march=armv8-a
        -ffast-math
        -funroll-loops
)

# C++ standard
set_target_properties(llm PROPERTIES
        CXX_STANDARD 17
        CXX_STANDARD_REQUIRED ON
)

# Link libraries
target_link_libraries(
        llm
        ${log-lib}
        llama
        ggml
)
