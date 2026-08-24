cmake_minimum_required(VERSION 3.22.1)
project(mkxp_engine_adapter_tests LANGUAGES CXX)

enable_testing()
add_executable(mkxp_engine_adapter_test
    mkxp_engine_adapter_test.cpp
    ../../main/cpp/mkxp_engine_adapter.cpp
)
target_include_directories(mkxp_engine_adapter_test PRIVATE ../../main/cpp)
target_compile_features(mkxp_engine_adapter_test PRIVATE cxx_std_20)
if(MSVC)
    target_compile_options(mkxp_engine_adapter_test PRIVATE /W4 /WX)
else()
    target_compile_options(mkxp_engine_adapter_test PRIVATE -Wall -Wextra -Werror)
endif()
add_test(NAME mkxp_engine_adapter_test COMMAND mkxp_engine_adapter_test)
