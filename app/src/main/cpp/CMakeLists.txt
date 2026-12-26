cmake_minimum_required(VERSION 3.18)
project(llm C CXX)

include(FetchContent)
set(BUILD_SHARED_LIBS OFF)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
foreach(opt LLAMA_BUILD_COMMON LLAMA_BUILD_TESTS LLAMA_BUILD_TOOLS LLAMA_BUILD_EXAMPLES
            LLAMA_BUILD_SERVER LLAMA_BUILD_APP LLAMA_BUILD_UI LLAMA_CURL GGML_NATIVE GGML_OPENMP GGML_LLAMAFILE)
    set(${opt} OFF CACHE BOOL "" FORCE)
endforeach()
FetchContent_Declare(llama
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG b9550
    GIT_SHALLOW TRUE)
FetchContent_MakeAvailable(llama)

add_library(llm SHARED llm.cpp gguf.cpp)
target_compile_options(llm PRIVATE -O3 -ffast-math)
target_link_libraries(llm PRIVATE llama)
