cmake_minimum_required(VERSION 3.28)
project(poco_native_tests LANGUAGES C CXX)
include(${CMAKE_CURRENT_LIST_DIR}/../../engine/src/main/cpp/core.cmake)

add_executable(poco_native_tests test_main.cpp)
poco_add_core(poco_native_tests)
if(ANDROID)
  target_compile_options(poco_native_tests PRIVATE -Oz)
  target_link_options(poco_native_tests PRIVATE -static)
else()
  # Host: lógica e escalar com ASan/UBSan; a sonda Vulkan usa o loader do host.
  target_compile_options(poco_native_tests PRIVATE -O1 -g -fsanitize=address,undefined
    -fno-sanitize-recover=all)
  target_link_options(poco_native_tests PRIVATE -fsanitize=address,undefined)
  if(EXISTS "${POCO_VULKAN_HEADERS}/vulkan/vulkan_core.h")
    add_executable(poco_vulkan_host vulkan_host.cpp ${POCO_CORE_DIR}/probe/vulkan_probe.cpp
      ${POCO_CORE_DIR}/probe/text.cpp)
    target_include_directories(poco_vulkan_host PRIVATE ${POCO_CORE_DIR})
    target_include_directories(poco_vulkan_host SYSTEM PRIVATE ${POCO_VULKAN_HEADERS})
    target_compile_features(poco_vulkan_host PRIVATE cxx_std_20)
    target_compile_options(poco_vulkan_host PRIVATE ${POCO_CXX_FLAGS} -O1 -g
      -fsanitize=address,undefined -fno-sanitize-recover=all)
    target_link_options(poco_vulkan_host PRIVATE -fsanitize=address,undefined)
    target_link_libraries(poco_vulkan_host PRIVATE ${CMAKE_DL_LIBS})
  endif()
endif()
