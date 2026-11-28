// SPDX-License-Identifier: GPL-3.0-or-later
// The JNI side of anki/Avif.kt: a bitmap's pixels, read where Android keeps them, written as a still AVIF.
#include <android/bitmap.h>
#include <jni.h>
#include <stdlib.h>

#include "lfg_avif.h"

// Returns 0 when [path] holds the picture, else an error code (nothing is left at [path]).
// The path crosses as UTF-8 bytes, never as jstring (modified UTF-8), as lfg_jni.cpp does.
JNIEXPORT jint JNICALL Java_io_github_beesan_lfg_anki_Avif_nativeWrite(JNIEnv* env, jclass clazz, jobject bitmap,
                                                                       jbyteArray path, jint quality, jint speed,
                                                                       jint threads) {
  (void)clazz;
  if (bitmap == NULL || path == NULL) return -1;
  const jsize length = (*env)->GetArrayLength(env, path);
  char* name = malloc((size_t)length + 1);
  if (name == NULL) return -1;
  (*env)->GetByteArrayRegion(env, path, 0, length, (jbyte*)name);
  name[length] = '\0';

  int result = -1;
  AndroidBitmapInfo info;
  void* pixels = NULL;
  if (AndroidBitmap_getInfo(env, bitmap, &info) == ANDROID_BITMAP_RESULT_SUCCESS &&
      info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 &&
      AndroidBitmap_lockPixels(env, bitmap, &pixels) == ANDROID_BITMAP_RESULT_SUCCESS) {
    result = lfg_avif_write((const uint8_t*)pixels, info.width, info.height, info.stride, quality, speed, threads, name);
    AndroidBitmap_unlockPixels(env, bitmap);
  }
  free(name);
  return result;
}

JNIEXPORT jint JNICALL Java_io_github_beesan_lfg_anki_Avif_nativeWriteAnimation(JNIEnv* env, jclass clazz,
                                                                                jobjectArray frames, jint width,
                                                                                jint height, jintArray durations,
                                                                                jbyteArray path, jint quality,
                                                                                jint speed, jint threads) {
  (void)clazz;
  if (frames == NULL || durations == NULL || path == NULL || width <= 0 || height <= 0) return -1;
  const jsize count = (*env)->GetArrayLength(env, frames);
  if (count <= 0 || (*env)->GetArrayLength(env, durations) < count) return -1;

  const jsize path_len = (*env)->GetArrayLength(env, path);
  char* name = malloc((size_t)path_len + 1);
  if (name == NULL) return -1;
  (*env)->GetByteArrayRegion(env, path, 0, path_len, (jbyte*)name);
  name[path_len] = '\0';

  const size_t frame_bytes = (size_t)width * (size_t)height * 3;
  uint8_t** rgb_frames = calloc((size_t)count, sizeof(uint8_t*));
  uint32_t* durations_u32 = malloc((size_t)count * sizeof(uint32_t));
  int result = -1;
  if (rgb_frames == NULL || durations_u32 == NULL) goto cleanup;

  jint* dur_elems = (*env)->GetIntArrayElements(env, durations, NULL);
  if (dur_elems == NULL) goto cleanup;
  for (jsize i = 0; i < count; ++i) {
    durations_u32[i] = dur_elems[i] > 0 ? (uint32_t)dur_elems[i] : 100u;
  }
  (*env)->ReleaseIntArrayElements(env, durations, dur_elems, JNI_ABORT);

  for (jsize i = 0; i < count; ++i) {
    jbyteArray arr = (jbyteArray)(*env)->GetObjectArrayElement(env, frames, i);
    if (arr == NULL || (size_t)(*env)->GetArrayLength(env, arr) < frame_bytes) {
      if (arr != NULL) (*env)->DeleteLocalRef(env, arr);
      goto cleanup;
    }
    rgb_frames[i] = malloc(frame_bytes);
    if (rgb_frames[i] == NULL) {
      (*env)->DeleteLocalRef(env, arr);
      goto cleanup;
    }
    (*env)->GetByteArrayRegion(env, arr, 0, (jsize)frame_bytes, (jbyte*)rgb_frames[i]);
    (*env)->DeleteLocalRef(env, arr);
  }

  result = lfg_avif_write_animation((const uint8_t* const*)rgb_frames, (uint32_t)count, (uint32_t)width,
                                    (uint32_t)height, durations_u32, quality, speed, threads, name);

cleanup:
  if (rgb_frames != NULL) {
    for (jsize i = 0; i < count; ++i) free(rgb_frames[i]);
    free(rgb_frames);
  }
  free(durations_u32);
  free(name);
  return result;
}
