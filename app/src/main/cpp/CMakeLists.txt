cmake_minimum_required(VERSION 3.22.1)

project(kernelvault_native)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(KERNELVAULT_MNN_BUILD_ROOT "${CMAKE_CURRENT_LIST_DIR}/third_party/mnn" CACHE PATH "Path to the vendored MNN Android runtime")
set(KERNELVAULT_MNN_INCLUDE_DIR "${KERNELVAULT_MNN_BUILD_ROOT}/include")
set(KERNELVAULT_MNN_LIBRARY "${CMAKE_CURRENT_LIST_DIR}/../jniLibs/arm64-v8a/libMNN.so")

add_library(kernelvault_native SHARED
    kernelvault_native.cpp
)

target_link_options(kernelvault_native PRIVATE "-Wl,-z,max-page-size=16384")

target_link_libraries(kernelvault_native
    PRIVATE
    android
    log
)

if (EXISTS "${KERNELVAULT_MNN_LIBRARY}" AND EXISTS "${KERNELVAULT_MNN_INCLUDE_DIR}")
    add_library(MNN SHARED IMPORTED GLOBAL)
    set_target_properties(MNN PROPERTIES IMPORTED_LOCATION "${KERNELVAULT_MNN_LIBRARY}")
    target_compile_definitions(kernelvault_native PRIVATE KERNELVAULT_HAS_MNN=1)
    target_include_directories(kernelvault_native PRIVATE "${KERNELVAULT_MNN_INCLUDE_DIR}")
    target_link_libraries(kernelvault_native PRIVATE MNN)
else()
    message(WARNING "KernelVault could not find libMNN.so in ${KERNELVAULT_MNN_BUILD_ROOT}; native bridge will build in fallback mode.")
endif()
