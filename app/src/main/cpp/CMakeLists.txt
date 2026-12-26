cmake_minimum_required(VERSION 3.22.1)
project("nutan2")

add_library(nutan_engine SHARED nutan_engine.cpp)
find_library(log-lib log)
target_link_libraries(nutan_engine ${log-lib})
