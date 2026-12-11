LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE := arecall_native
LOCAL_SRC_FILES := recall_guard.cpp
LOCAL_LDLIBS := -llog -landroid -ldl
LOCAL_CPPFLAGS := -std=c++20 -fvisibility=hidden -fno-exceptions -fno-rtti -Wall -Wextra -Wno-unused-parameter
include $(BUILD_SHARED_LIBRARY)
