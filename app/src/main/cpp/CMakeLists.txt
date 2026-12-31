cmake_minimum_required(VERSION 3.22.1)
project("qxnative")

add_library(qxnative SHARED qx_native.cpp)

if(DEFINED QX_CERT_SHA256 AND NOT "${QX_CERT_SHA256}" STREQUAL "")
    target_compile_definitions(qxnative PRIVATE QX_EXPECTED_CERT="${QX_CERT_SHA256}")
endif()

find_library(log-lib log)
target_link_libraries(qxnative ${log-lib})
