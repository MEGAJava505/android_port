#pragma once

/* Android/NDK feature contract for the pinned generic pixman build. */
#define PACKAGE "pixman"
#define HAVE_PTHREADS 1
#define HAVE_SIGACTION 1
#define HAVE_ALARM 1
#define HAVE_MPROTECT 1
#define HAVE_GETPAGESIZE 1
#define HAVE_MMAP 1
#define HAVE_GETTIMEOFDAY 1
#define HAVE_POSIX_MEMALIGN 1
#define HAVE_SYS_MMAN_H 1
#define HAVE_FENV_H 1
#define HAVE_UNISTD_H 1
#define TLS __thread
#define TOOLCHAIN_SUPPORTS_ATTRIBUTE_CONSTRUCTOR 1
#define TOOLCHAIN_SUPPORTS_ATTRIBUTE_DESTRUCTOR 1
#define HAVE_BUILTIN_CLZ 1
#define HAVE_GCC_VECTOR_EXTENSIONS 1
#define SIZEOF_LONG 8
