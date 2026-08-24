# Local build-tree package bridge for upstream projects that call find_package(SDL2).
# SDL2 itself is built by the parent project; no installed package or prebuilt is used.
if(NOT TARGET SDL2::SDL2-static)
    set(SDL2_FOUND FALSE)
    set(SDL2_NOT_FOUND_MESSAGE "SDL2::SDL2-static must exist before loading the local SDL2 package bridge")
    return()
endif()

get_target_property(_sdl2_include_dirs SDL2::SDL2-static INTERFACE_INCLUDE_DIRECTORIES)
if(NOT _sdl2_include_dirs)
    set(SDL2_FOUND FALSE)
    set(SDL2_NOT_FOUND_MESSAGE "SDL2::SDL2-static does not publish its build include directories")
    return()
endif()

set(SDL2_INCLUDE_DIRS "${_sdl2_include_dirs}")
set(SDL2_LIBRARIES SDL2::SDL2-static)
set(SDL2_FOUND TRUE)
unset(_sdl2_include_dirs)
