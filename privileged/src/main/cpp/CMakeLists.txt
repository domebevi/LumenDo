cmake_minimum_required(VERSION 3.22.1)
project(lumenseat C)

# a program, named as a library so the installer unpacks it where it may be run
add_executable(liblumenseat.so seat.c seat_map.c)
target_compile_options(liblumenseat.so PRIVATE -std=gnu11 -Wall -Wextra -Werror -O2 -fstack-protector-strong)
target_link_options(liblumenseat.so PRIVATE -Wl,-z,relro,-z,now -Wl,-z,max-page-size=16384)
