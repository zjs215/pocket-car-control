cmake_minimum_required(VERSION 3.22.1)
project(parking_rapidocr LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

if(NOT DEFINED NCNN_CMAKE_DIR OR NOT DEFINED OPENCV_CMAKE_DIR OR NOT DEFINED RAPIDOCR_CPP_DIR)
    message(FATAL_ERROR "NCNN_CMAKE_DIR, OPENCV_CMAKE_DIR, and RAPIDOCR_CPP_DIR must be provided")
endif()

set(ncnn_DIR "${NCNN_CMAKE_DIR}")
find_package(ncnn REQUIRED)

set(OpenCV_DIR "${OPENCV_CMAKE_DIR}")
find_package(OpenCV REQUIRED core imgproc)

add_library(
    parking_rapidocr
    SHARED
    "${RAPIDOCR_CPP_DIR}/src/clipper.cpp"
    "${RAPIDOCR_CPP_DIR}/src/OcrUtils.cpp"
    "${CMAKE_CURRENT_SOURCE_DIR}/parking_rapidocr_jni.cpp"
)

target_include_directories(
    parking_rapidocr
    PRIVATE
    "${RAPIDOCR_CPP_DIR}/include"
    ${OpenCV_INCLUDE_DIRS}
)

target_compile_options(
    parking_rapidocr
    PRIVATE
    -O3
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -fopenmp
)

# 16 KB ELF LOAD segment alignment (Android 15/16+ arm64 flagships) and static OpenMP
# so the dynamic library depends strictly on public Android NDK system libraries.
target_link_options(
    parking_rapidocr
    PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
    "-Wl,--gc-sections"
    "-Wl,--exclude-libs,ALL"
    "-static-openmp"
    "-s"
)

target_link_libraries(
    parking_rapidocr
    PRIVATE
    ncnn
    ${OpenCV_LIBS}
    jnigraphics
    android
    log
)
