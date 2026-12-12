cmake_minimum_required(VERSION 3.22.1)
project(openstudio)

add_library(openstudio SHARED
    g711.cpp
    md5.cpp
    dtmf_goertzel.cpp
    pbx.cpp
    openstudio_jni.cpp)

target_compile_features(openstudio PRIVATE cxx_std_17)
target_compile_options(openstudio PRIVATE -Wall -Wno-unused-function)

find_library(log-lib log)
target_link_libraries(openstudio ${log-lib})
