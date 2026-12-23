# Núcleo sem JNI (detecção + kernels), partilhado entre a biblioteca e tests/native.
set(POCO_CORE_DIR ${CMAKE_CURRENT_LIST_DIR})

if(ANDROID_ABI STREQUAL "arm64-v8a")
  set(POCO_ARM 64)
elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
  set(POCO_ARM 32)
else()
  set(POCO_ARM 0)
endif()

# Base: nunca pode conter instruções opcionais.
# armv7: o NDK r28 recusa ANDROID_ARM_NEON=OFF, mas o -mfpu posterior abaixo
# sobrepõe-se ao do toolchain para o nosso código (a NEON só é usada após HWCAP).
set(POCO_BASE_FLAGS -fvisibility=hidden -ffunction-sections -fdata-sections -fno-stack-check)
if(POCO_ARM EQUAL 64)
  list(APPEND POCO_BASE_FLAGS -march=armv8-a -mno-outline-atomics)
elseif(POCO_ARM EQUAL 32)
  list(APPEND POCO_BASE_FLAGS -march=armv7-a -mfpu=vfpv3-d16)
endif()
set(POCO_CXX_FLAGS -fno-exceptions -fno-rtti -fno-threadsafe-statics -Wall -Wextra -Werror)

set(POCO_CORE_SOURCES
  ${POCO_CORE_DIR}/cpu/cpu_info.cpp
  ${POCO_CORE_DIR}/kernels/dispatch.cpp
  ${POCO_CORE_DIR}/kernels/dot_scalar.cpp
  ${POCO_CORE_DIR}/probe/text.cpp)

# Um .cpp por extensão; as flags opcionais ficam confinadas ao respetivo ficheiro.
set(POCO_OPTIONAL_SOURCES)
macro(poco_optional file flags64 flags32)
  if((POCO_ARM EQUAL 64 AND NOT "${flags64}" STREQUAL "") OR
     (POCO_ARM EQUAL 32 AND NOT "${flags32}" STREQUAL ""))
    list(APPEND POCO_OPTIONAL_SOURCES ${POCO_CORE_DIR}/kernels/${file})
    if(POCO_ARM EQUAL 64)
      set(_f "${flags64}")
    else()
      set(_f "${flags32}")
    endif()
    # DIRECTORY-scope: tem de ser chamado no mesmo diretório do alvo (include()).
    set_source_files_properties(${POCO_CORE_DIR}/kernels/${file} PROPERTIES COMPILE_OPTIONS "${_f}")
  endif()
endmacro()
poco_optional(dot_neon.cpp     "-march=armv8-a+simd"    "-march=armv7-a;-mfpu=neon")
poco_optional(dot_dotprod.cpp  "-march=armv8-a+dotprod" "-march=armv8.2-a+dotprod;-mfpu=neon-fp-armv8")
poco_optional(dot_i8mm.cpp     "-march=armv8-a+i8mm"    "-march=armv8.2-a+i8mm;-mfpu=neon-fp-armv8")
poco_optional(check_fp16.cpp   "-march=armv8-a+fp16"    "-march=armv8.2-a+fp16;-mfpu=neon-fp-armv8")
poco_optional(check_bf16.cpp   "-march=armv8-a+bf16"    "-march=armv8.2-a+bf16;-mfpu=neon-fp-armv8")
poco_optional(check_crc32.cpp  "-march=armv8-a+crc"     "-march=armv8-a+crc;-mfpu=neon-fp-armv8")
poco_optional(check_aes.cpp    "-march=armv8-a+aes"     "-march=armv8-a;-mfpu=crypto-neon-fp-armv8")
poco_optional(check_pmull.cpp  "-march=armv8-a+aes"     "-march=armv8-a;-mfpu=crypto-neon-fp-armv8")
poco_optional(check_sha2.cpp   "-march=armv8-a+sha2"    "-march=armv8-a;-mfpu=crypto-neon-fp-armv8")
poco_optional(check_atomics.cpp "-march=armv8-a+lse"    "")

include(FetchContent)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(BUILD_EXECUTABLE OFF CACHE BOOL "" FORCE)
set(ENABLE_INSTALL OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
# Offline: -DFETCHCONTENT_SOURCE_DIR_CPU_FEATURES=<dir>
FetchContent_Declare(cpu_features
  URL https://github.com/google/cpu_features/archive/refs/tags/v0.9.0.tar.gz
  URL_HASH SHA256=bdb3484de8297c49b59955c3b22dba834401bc2df984ef5cfc17acbe69c5018e
  DOWNLOAD_EXTRACT_TIMESTAMP FALSE
  EXCLUDE_FROM_ALL)
FetchContent_MakeAvailable(cpu_features)
# Inclui as OBJECT libraries internas: sem isto hwcaps.c sairia com NEON em armv7.
foreach(_t cpu_features utils unix_based_hardware_detection)
  if(TARGET ${_t})
    set_target_properties(${_t} PROPERTIES POSITION_INDEPENDENT_CODE ON)
    target_compile_options(${_t} PRIVATE ${POCO_BASE_FLAGS})
  endif()
endforeach()

function(poco_add_core target)
  target_sources(${target} PRIVATE ${POCO_CORE_SOURCES} ${POCO_OPTIONAL_SOURCES})
  target_include_directories(${target} PRIVATE ${POCO_CORE_DIR})
  target_compile_features(${target} PRIVATE cxx_std_20)
  target_compile_options(${target} PRIVATE ${POCO_BASE_FLAGS} ${POCO_CXX_FLAGS})
  target_link_libraries(${target} PRIVATE CpuFeatures::cpu_features)
  # Sem dependência de libc++ (independente de ANDROID_STL).
  if(ANDROID)
    target_link_options(${target} PRIVATE -nostdlib++)
  endif()
endfunction()
