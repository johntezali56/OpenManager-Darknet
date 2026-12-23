/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 *
 * Lightweight native Python 3 runner powered by PocketPy v2.2.1 (MIT).
 * Packaged as libom_py.so in nativeLibraryDir so it runs cleanly on
 * Android 10-16 (W^X / SELinux) with zero root and zero Termux dependency.
 */

#include "pocketpy.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define OM_PY_MAX_SCRIPT_BYTES (16u * 1024u * 1024u)
#define OM_PY_REPL_LINE_MAX    8192

static char* read_stream_bounded(FILE* fp, size_t* out_len) {
    size_t cap = 4096;
    size_t len = 0;
    char* buf = (char*)malloc(cap + 1);
    if (!buf) return NULL;
    for (;;) {
        size_t avail = cap - len;
        if (avail == 0) {
            if (cap >= OM_PY_MAX_SCRIPT_BYTES) {
                free(buf);
                fprintf(stderr, "om-py: script exceeds %u bytes limit\n", OM_PY_MAX_SCRIPT_BYTES);
                return NULL;
            }
            size_t next = cap * 2;
            if (next > OM_PY_MAX_SCRIPT_BYTES) next = OM_PY_MAX_SCRIPT_BYTES;
            char* grown = (char*)realloc(buf, next + 1);
            if (!grown) {
                free(buf);
                return NULL;
            }
            buf = grown;
            cap = next;
            avail = cap - len;
        }
        size_t n = fread(buf + len, 1, avail, fp);
        len += n;
        if (n < avail) {
            if (ferror(fp)) {
                free(buf);
                return NULL;
            }
            break;
        }
    }
    buf[len] = '\0';
    if (out_len) *out_len = len;
    return buf;
}

static char* read_file_bounded(const char* path, size_t* out_len) {
    FILE* fp = fopen(path, "rb");
    if (!fp) {
        fprintf(stderr, "om-py: cannot open '%s'\n", path);
        return NULL;
    }
    char* data = read_stream_bounded(fp, out_len);
    fclose(fp);
    return data;
}

static int run_repl(void) {
    char line[OM_PY_REPL_LINE_MAX];
    printf("OpenManager Python (PocketPy %s)\n", PK_VERSION);
    for (;;) {
        fputs(">>> ", stdout);
        fflush(stdout);
        if (!fgets(line, sizeof(line), stdin)) {
            putchar('\n');
            break;
        }
        if (line[0] == '\0' || line[0] == '\n') continue;
        if (!py_exec(line, "<stdin>", SINGLE_MODE, NULL)) {
            py_printexc();
            py_clearexc(NULL);
        }
    }
    return 0;
}

static void set_sys_argv(int count, char** args) {
    py_GlobalRef sys = py_getmodule("sys");
    py_Ref argv_list = py_getdict(sys, py_name("argv"));
    py_list_clear(argv_list);
    for (int k = 0; k < count; k++) {
        py_newstr(py_list_emplace(argv_list), args[k]);
    }
}

int main(int argc, char** argv) {
    int i = 1;
    const char* code_arg = NULL;

    while (i < argc && argv[i][0] == '-' && argv[i][1] != '\0') {
        const char* opt = argv[i];
        if (strcmp(opt, "--") == 0) {
            i++;
            break;
        } else if (strcmp(opt, "-u") == 0) {
            setvbuf(stdout, NULL, _IONBF, 0);
            setvbuf(stderr, NULL, _IONBF, 0);
            i++;
        } else if (strcmp(opt, "-V") == 0 || strcmp(opt, "--version") == 0) {
            printf("Python 3 (PocketPy %s)\n", PK_VERSION);
            return 0;
        } else if (strcmp(opt, "-c") == 0) {
            if (i + 1 >= argc) {
                fprintf(stderr, "om-py: -c requires an argument\n");
                return 2;
            }
            code_arg = argv[i + 1];
            i += 1;
            break;
        } else if (strcmp(opt, "-h") == 0 || strcmp(opt, "--help") == 0) {
            printf("Usage: om-py [-u] [-V] [-c code | script.py [args...] | -]\n");
            return 0;
        } else {
            fprintf(stderr, "om-py: unknown option '%s'\n", opt);
            return 2;
        }
    }

    py_initialize();
    int exit_code = 0;

    if (code_arg != NULL) {
        argv[i] = (char*)"-c";
        set_sys_argv(argc - i, argv + i);
        if (!py_exec(code_arg, "<string>", EXEC_MODE, NULL)) {
            py_printexc();
            exit_code = 1;
        }
    } else if (i >= argc) {
        char* empty_argv[1] = { (char*)"" };
        set_sys_argv(1, empty_argv);
        exit_code = run_repl();
    } else if (strcmp(argv[i], "-") == 0) {
        set_sys_argv(argc - i, argv + i);
        char* src = read_stream_bounded(stdin, NULL);
        if (!src) {
            exit_code = 2;
        } else {
            if (!py_exec(src, "<stdin>", EXEC_MODE, NULL)) {
                py_printexc();
                exit_code = 1;
            }
            free(src);
        }
    } else {
        const char* script = argv[i];
        set_sys_argv(argc - i, argv + i);
        char* src = read_file_bounded(script, NULL);
        if (!src) {
            exit_code = 2;
        } else {
            if (!py_exec(src, script, EXEC_MODE, NULL)) {
                py_printexc();
                exit_code = 1;
            }
            free(src);
        }
    }

    py_finalize();
    return exit_code;
}
