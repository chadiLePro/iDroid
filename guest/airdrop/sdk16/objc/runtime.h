// SPDX-License-Identifier: GPL-3.0-or-later

// What AirDrop.m uses of iOS, declared for scripts/build-airdrop16.sh, which has no Apple SDK.
#pragma once
typedef struct objc_method* Method;
Class objc_getClass(const char*);
Class class_getSuperclass(Class);
Method class_getInstanceMethod(Class, SEL);
IMP class_getMethodImplementation(Class, SEL);
IMP class_replaceMethod(Class, SEL, IMP, const char*);
BOOL class_addMethod(Class, SEL, IMP, const char*);
const char* method_getTypeEncoding(Method);
SEL sel_registerName(const char*);
