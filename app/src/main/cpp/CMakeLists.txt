cmake_minimum_required(VERSION 3.18)
project(llm CXX)
add_library(llm SHARED llm.cpp)
target_compile_options(llm PRIVATE -O3 -ffast-math)
