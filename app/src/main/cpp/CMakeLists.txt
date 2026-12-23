cmake_minimum_required(VERSION 3.22.1)
project(phone_pty LANGUAGES C)
add_library(phone_pty SHARED phone_pty.c)
target_compile_options(phone_pty PRIVATE -Wall -Wextra -Werror)
