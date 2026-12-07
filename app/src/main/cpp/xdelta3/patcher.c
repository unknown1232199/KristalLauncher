#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include "xdelta3.h"
#include "xdelta3.c"

static char last_error[256] = "Sin información adicional.";

static int apply_xdelta(FILE *patch_file, FILE *source_file, FILE *output_file) {
    int result = 0;
    int read_size = 0;
    const int buffer_size = 1024 * 1024;
    void *input_buffer = NULL;
    struct stat source_stat;
    xd3_stream stream;
    xd3_config config;
    xd3_source source;

    memset(&stream, 0, sizeof(stream));
    memset(&source, 0, sizeof(source));
    if (fstat(fileno(source_file), &source_stat) != 0) return 20;
    if (fseeko(source_file, 0, SEEK_SET) != 0) return 22;

    xd3_init_config(&config, XD3_ADLER32);
    config.winsize = buffer_size;
    int config_result = xd3_config_stream(&stream, &config);
    if (config_result != 0) {
        snprintf(last_error, sizeof(last_error), "No se pudo configurar Xdelta: %s (código %d)",
                 xd3_errstring(&stream), config_result);
        return 27;
    }

    source.blksize = buffer_size;
    source.curblk = malloc(source.blksize);
    if (source.curblk == NULL) {
        result = 21;
        goto cleanup;
    }
    source.onblk = fread((void *)source.curblk, 1, source.blksize, source_file);
    source.curblkno = 0;
    if (ferror(source_file)) {
        result = 22;
        goto cleanup;
    }
    xd3_set_source(&stream, &source);

    input_buffer = malloc(buffer_size);
    if (input_buffer == NULL) {
        result = 23;
        goto cleanup;
    }
    if (fseeko(patch_file, 0, SEEK_SET) != 0) {
        result = 24;
        goto cleanup;
    }

    do {
        read_size = (int)fread(input_buffer, 1, buffer_size, patch_file);
        if (ferror(patch_file)) {
            result = 24;
            goto cleanup;
        }
        if (read_size < buffer_size) xd3_set_flags(&stream, XD3_FLUSH | stream.flags);
        xd3_avail_input(&stream, input_buffer, read_size);

        for (;;) {
            result = xd3_decode_input(&stream);
            if (result == XD3_INPUT) break;
            if (result == XD3_OUTPUT) {
                if (fwrite(stream.next_out, 1, stream.avail_out, output_file) != stream.avail_out) {
                    result = 25;
                    goto cleanup;
                }
                xd3_consume_output(&stream);
                continue;
            }
            if (result == XD3_GETSRCBLK) {
                off_t offset = (off_t)source.blksize * (off_t)source.getblkno;
                if (fseeko(source_file, offset, SEEK_SET) != 0) {
                    result = 26;
                    goto cleanup;
                }
                source.onblk = fread((void *)source.curblk, 1, source.blksize, source_file);
                if (ferror(source_file)) {
                    result = 26;
                    goto cleanup;
                }
                source.curblkno = source.getblkno;
                continue;
            }
            if (result == XD3_GOTHEADER || result == XD3_WINSTART || result == XD3_WINFINISH) continue;
            const char *decode_error = xd3_strerror(result);
            snprintf(last_error, sizeof(last_error), "El parche no se pudo decodificar: %s. %s (código %d)",
                     decode_error != NULL ? decode_error : "error interno del decodificador",
                     xd3_errstring(&stream), result);
            result = 27;
            goto cleanup;
        }
    } while (read_size == buffer_size);

    result = fflush(output_file) == 0 ? 0 : 25;

cleanup:
    free(input_buffer);
    free((void *)source.curblk);
    xd3_close_stream(&stream);
    xd3_free_stream(&stream);
    return result;
}

JNIEXPORT jint JNICALL
Java_kwz_love2d_launcher_util_XdeltaNative_nativeApplyPatch(
        JNIEnv *env, jobject instance, jstring patch_path,
        jstring source_path, jstring output_path) {
    const char *patch_name = (*env)->GetStringUTFChars(env, patch_path, NULL);
    const char *source_name = (*env)->GetStringUTFChars(env, source_path, NULL);
    const char *output_name = (*env)->GetStringUTFChars(env, output_path, NULL);
    FILE *patch = NULL;
    FILE *source = NULL;
    FILE *output = NULL;
    int result = 10;

    snprintf(last_error, sizeof(last_error), "Sin información adicional.");
    if (patch_name == NULL || source_name == NULL || output_name == NULL) {
        snprintf(last_error, sizeof(last_error), "No se pudieron leer las rutas de archivos.");
        goto done;
    }
    patch = fopen(patch_name, "rb");
    if (patch == NULL) { result = 10; snprintf(last_error, sizeof(last_error), "No se pudo abrir el archivo de parche."); goto done; }
    source = fopen(source_name, "rb");
    if (source == NULL) { result = 11; snprintf(last_error, sizeof(last_error), "No se pudo abrir el archivo base."); goto done; }
    output = fopen(output_name, "wb");
    if (output == NULL) { result = 12; snprintf(last_error, sizeof(last_error), "No se pudo crear el archivo de salida."); goto done; }
    result = apply_xdelta(patch, source, output);

done:
    if (output != NULL) fclose(output);
    if (source != NULL) fclose(source);
    if (patch != NULL) fclose(patch);
    if (patch_name != NULL) (*env)->ReleaseStringUTFChars(env, patch_path, patch_name);
    if (source_name != NULL) (*env)->ReleaseStringUTFChars(env, source_path, source_name);
    if (output_name != NULL) (*env)->ReleaseStringUTFChars(env, output_path, output_name);
    return result;
}

JNIEXPORT jstring JNICALL
Java_kwz_love2d_launcher_util_XdeltaNative_nativeGetLastError(JNIEnv *env, jobject instance) {
    return (*env)->NewStringUTF(env, last_error);
}
