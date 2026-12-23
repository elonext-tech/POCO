cmake_minimum_required(VERSION 3.28)
project(poco_engine LANGUAGES C CXX)

if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

include(core.cmake)

add_library(poco_engine SHARED
  jni/jni_bridge.cpp
  probe/neural_probe.cpp
  probe/system_probe.cpp
  probe/vulkan_probe.cpp)
poco_add_core(poco_engine)
# Sem caminhos da máquina no binário: o mesmo código gera a mesma biblioteca em qualquer pasta.
target_compile_options(poco_engine PRIVATE -Oz
  -ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=. -ffile-prefix-map=${CMAKE_CURRENT_BINARY_DIR}=build
  -fdebug-compilation-dir=.)
target_link_libraries(poco_engine PRIVATE dl)
target_link_options(poco_engine PRIVATE
  -Wl,--build-id=none
  -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,relro -Wl,-z,now -Wl,-z,noexecstack
  -Wl,--no-undefined -Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map)
set_target_properties(poco_engine PROPERTIES LINK_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/exports.map)
if(CMAKE_SIZEOF_VOID_P EQUAL 8)
  target_link_options(poco_engine PRIVATE -Wl,-z,max-page-size=16384)
endif()
