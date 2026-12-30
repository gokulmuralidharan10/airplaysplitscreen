cmake_minimum_required(VERSION 3.22)
project(splitcast C CXX)

set(CMAKE_CXX_STANDARD 17)
set(TP ${CMAKE_CURRENT_SOURCE_DIR}/third_party)

if(ANDROID)
  add_library(crypto STATIC IMPORTED)
  set_target_properties(crypto PROPERTIES
      IMPORTED_LOCATION ${TP}/openssl/lib/${ANDROID_ABI}/libcrypto.a
      INTERFACE_INCLUDE_DIRECTORIES ${TP}/openssl/include/${ANDROID_ABI})
  set(CRYPTO_LIB crypto)
  set(PLATFORM_LIBS log)
else()
  # Desktop build, used by tools/host-test.sh
  find_package(OpenSSL REQUIRED)
  find_package(JNI REQUIRED)
  include_directories(${JNI_INCLUDE_DIRS})
  set(CRYPTO_LIB OpenSSL::Crypto)
  set(PLATFORM_LIBS pthread)
endif()

file(GLOB PLIST_SRC ${TP}/libplist/src/*.c ${TP}/libplist/libcnary/*.c)
add_library(plist STATIC ${PLIST_SRC})
target_include_directories(plist
    PUBLIC ${TP}/libplist/include
    PRIVATE ${TP}/libplist/src ${TP}/libplist/libcnary/include)
target_compile_definitions(plist PRIVATE
    PACKAGE_VERSION="2.7.0" HAVE_STRNDUP HAVE_MEMMEM HAVE_STRPTIME _GNU_SOURCE
    HAVE_LOCALTIME_R HAVE_GMTIME_R HAVE_TM_TM_GMTOFF HAVE_TM_TM_ZONE LIBPLIST_STATIC)

# UxPlay's protocol library, unmodified. Our dns_sd.h stands in for Bonjour.
file(GLOB UXPLAY_SRC
    ${TP}/uxplay/lib/*.c ${TP}/uxplay/lib/playfair/*.c ${TP}/uxplay/lib/llhttp/*.c)
add_library(airplay STATIC ${UXPLAY_SRC} dns_sd_shim.c)
target_include_directories(airplay
    PUBLIC ${TP}/uxplay/lib ${CMAKE_CURRENT_SOURCE_DIR}
    PRIVATE ${TP}/uxplay/lib/playfair ${TP}/uxplay/lib/llhttp)
target_compile_definitions(airplay PRIVATE
    NOHOLD PLIST_210 PLIST_230 _GNU_SOURCE OPENSSL_API_COMPAT=0x10101000L)
target_link_libraries(airplay PUBLIC plist ${CRYPTO_LIB})

add_library(splitcast SHARED splitcast_jni.cpp)
target_link_libraries(splitcast PRIVATE airplay ${PLATFORM_LIBS} m)
if(ANDROID)
  # 16 KB page support, required by some newer devices
  target_link_options(splitcast PRIVATE -Wl,-z,max-page-size=16384)
endif()
set_target_properties(plist airplay PROPERTIES POSITION_INDEPENDENT_CODE ON)
