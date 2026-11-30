cmake_minimum_required(VERSION 3.22.1)
project(infinity_rdp_bootstrap LANGUAGES C CXX)

# This target is intentionally a bootstrap-only native library.
# It does not link FreeRDP, open sockets, authenticate, or create sessions.
add_library(infinity_rdp_bootstrap SHARED
    infinity_rdp_bootstrap.cpp
)

target_compile_features(infinity_rdp_bootstrap PRIVATE cxx_std_17)

target_compile_options(infinity_rdp_bootstrap PRIVATE
    -Wall
    -Wextra
    -Werror
    -fvisibility=hidden
)

target_compile_definitions(infinity_rdp_bootstrap PRIVATE
    INFINITY_RDP_ENGINE_DISABLED=1
)
