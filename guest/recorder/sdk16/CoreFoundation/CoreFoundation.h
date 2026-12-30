// SPDX-License-Identifier: GPL-3.0-or-later

// What the encoder uses of iOS, declared for scripts/build-recorder16.sh, which has no Apple SDK.
#pragma once
#include <stddef.h>
#include <stdint.h>
typedef const void* CFTypeRef;
typedef const struct __CFAllocator* CFAllocatorRef;
typedef const struct __CFString* CFStringRef;
typedef const struct __CFDictionary* CFDictionaryRef;
typedef struct __CFDictionary* CFMutableDictionaryRef;
typedef const struct __CFArray* CFArrayRef;
typedef const struct __CFBoolean* CFBooleanRef;
typedef const struct __CFNumber* CFNumberRef;
typedef unsigned char Boolean;
typedef long CFIndex;
typedef unsigned long CFTypeID;
#define CFSTR(s) ((CFStringRef)__builtin___CFStringMakeConstantString("" s ""))
extern const CFBooleanRef kCFBooleanTrue, kCFBooleanFalse;
enum { kCFNumberIntType = 9 };
CFTypeRef CFRetain(CFTypeRef);
void CFRelease(CFTypeRef);
Boolean CFEqual(CFTypeRef, CFTypeRef);
CFTypeID CFGetTypeID(CFTypeRef);
CFTypeID CFNumberGetTypeID(void);
CFTypeID CFStringGetTypeID(void);
CFNumberRef CFNumberCreate(CFAllocatorRef, CFIndex, const void*);
void CFDictionarySetValue(CFMutableDictionaryRef, const void*, const void*);
const void* CFArrayGetValueAtIndex(CFArrayRef, CFIndex);
