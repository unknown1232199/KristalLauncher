add_library(xdelta3 SHARED patcher.c)
target_include_directories(xdelta3 PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_definitions(xdelta3 PRIVATE XD3_ENCODER=0 XD3_DEBUG=0)
target_compile_options(xdelta3 PRIVATE -Wno-unused-parameter -Wno-unused-function -Wno-sign-compare)
