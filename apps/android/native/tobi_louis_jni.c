/* Thin replaceable shared-library adapter for Liblouis. No document storage or network. */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <liblouis.h>

_Static_assert(sizeof(widechar) == 4, "Tobi requires Liblouis configured with --enable-ucs4");
#define MAX_INPUT 50000
#define MODE (dotsIO | ucBrl)

static void fail(JNIEnv *env, const char *message) {
    jclass type = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (type) (*env)->ThrowNew(env, type, message);
}

JNIEXPORT jstring JNICALL
Java_com_lightworldtech_tobiassistant_domain_braille_NativeLiblouis_translateNative(
    JNIEnv *env, jclass cls, jstring table_path, jstring line, jboolean to_print) {
    (void)cls;
    if (!table_path || !line || (*env)->GetStringLength(env, line) > MAX_INPUT) {
        fail(env, "Invalid Liblouis input."); return NULL;
    }
    const char *table = (*env)->GetStringUTFChars(env, table_path, NULL);
    const jchar *chars = (*env)->GetStringChars(env, line, NULL);
    int utf16_len = (*env)->GetStringLength(env, line);
    widechar *input = NULL, *output = NULL;
    jchar *result = NULL;
    jstring value = NULL;
    if (!table || !chars) goto done;
    if (utf16_len == 0) { value = (*env)->NewString(env, chars, 0); goto done; }
    input = calloc((size_t)utf16_len, sizeof(widechar));
    int capacity = utf16_len * 16 + 256;
    output = calloc((size_t)capacity, sizeof(widechar));
    result = calloc((size_t)capacity * 2, sizeof(jchar));
    if (!input || !output || !result) { fail(env, "Not enough memory for Braille conversion."); goto done; }
    int count = 0;
    for (int i = 0; i < utf16_len; i++) {
        uint32_t cp = chars[i];
        if (cp >= 0xd800 && cp <= 0xdbff) {
            if (i + 1 >= utf16_len || chars[i+1] < 0xdc00 || chars[i+1] > 0xdfff) { fail(env, "Invalid Unicode."); goto done; }
            cp = 0x10000 + ((cp - 0xd800) << 10) + (chars[++i] - 0xdc00);
        } else if (cp >= 0xdc00 && cp <= 0xdfff) { fail(env, "Invalid Unicode."); goto done; }
        input[count++] = cp;
    }
    int input_length = count, output_length = capacity;
    int ok = to_print
        ? lou_backTranslateString(table, input, &input_length, output, &output_length, NULL, NULL, MODE)
        : lou_translateString(table, input, &input_length, output, &output_length, NULL, NULL, MODE);
    if (!ok || input_length != count || output_length < 0 || output_length > capacity) {
        fail(env, "Liblouis did not complete conversion. No partial output was returned."); goto done;
    }
    int result_length = 0;
    for (int i = 0; i < output_length; i++) {
        uint32_t cp = output[i];
        if ((!to_print && (cp < 0x2800 || cp > 0x28ff)) || cp > 0x10ffff || (cp >= 0xd800 && cp <= 0xdfff)) {
            fail(env, "Liblouis returned invalid output."); goto done;
        }
        if (cp < 0x10000) result[result_length++] = (jchar)cp;
        else { cp -= 0x10000; result[result_length++] = (jchar)(0xd800 + (cp >> 10)); result[result_length++] = (jchar)(0xdc00 + (cp & 0x3ff)); }
    }
    value = (*env)->NewString(env, result, result_length);
done:
    free(input); free(output); free(result);
    if (table) (*env)->ReleaseStringUTFChars(env, table_path, table);
    if (chars) (*env)->ReleaseStringChars(env, line, chars);
    return value;
}

JNIEXPORT jboolean JNICALL
Java_com_lightworldtech_tobiassistant_domain_braille_NativeLiblouis_checkTableNative(
    JNIEnv *env, jclass cls, jstring table_path) {
    (void)cls;
    if (!table_path) return JNI_FALSE;
    const char *table = (*env)->GetStringUTFChars(env, table_path, NULL);
    if (!table) return JNI_FALSE;
    int ok = lou_checkTable(table);
    (*env)->ReleaseStringUTFChars(env, table_path, table);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_lightworldtech_tobiassistant_domain_braille_NativeLiblouis_versionNative(
    JNIEnv *env, jclass cls) {
    (void)cls; return (*env)->NewStringUTF(env, lou_version());
}
