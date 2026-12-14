#define _GNU_SOURCE
#include <dlfcn.h>
#include <limits.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

typedef int (*OmCliFn)(int argc, char **argv);

int main(int argc, char **argv) {
    char exe[PATH_MAX];
    ssize_t n = readlink("/proc/self/exe", exe, sizeof(exe) - 1);
    if (n <= 0) {
        fprintf(stderr, "om-launcher: cannot resolve /proc/self/exe\n");
        return 127;
    }
    exe[n] = '\0';

    char *slash = strrchr(exe, '/');
    const char *exe_name = slash ? (slash + 1) : exe;
    int is_extract = (strcmp(exe_name, "libomextractbin.so") == 0);

    char lib[PATH_MAX];
    if (slash) {
        size_t dir_len = (size_t)(slash - exe);
        static const char suffix[] = "/libomextract.so";
        if (dir_len + sizeof(suffix) > sizeof(lib)) {
            fprintf(stderr, "om-launcher: path too long\n");
            if (is_extract) {
                printf("R 9 0 0 0 0 0 0 0 0 0\n");
                fflush(stdout);
            }
            return 127;
        }
        memcpy(lib, exe, dir_len);
        memcpy(lib + dir_len, suffix, sizeof(suffix));
    } else {
        snprintf(lib, sizeof(lib), "./libomextract.so");
    }

    void *handle = dlopen(lib, RTLD_NOW | RTLD_LOCAL);
    if (!handle) {
        const char *err = dlerror();
        fprintf(stderr, "om-launcher: cannot load %s: %s\n", lib, err ? err : "?");
        if (is_extract) {
            printf("R 9 0 0 0 0 0 0 0 0 0\n");
            fflush(stdout);
        }
        return 127;
    }

    const char *sym_name = is_extract ? "om_extract_cli" : "om_box_cli";
    void *sym = dlsym(handle, sym_name);
    if (!sym) {
        fprintf(stderr, "om-launcher: %s missing in %s\n", sym_name, lib);
        if (is_extract) {
            printf("R 9 0 0 0 0 0 0 0 0 0\n");
            fflush(stdout);
        }
        return 127;
    }

    OmCliFn fn = (OmCliFn)sym;
    return fn(argc, argv);
}
