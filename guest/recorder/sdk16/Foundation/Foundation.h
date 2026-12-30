// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <CoreFoundation/CoreFoundation.h>
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>
typedef struct objc_class* Class;
typedef struct objc_object { Class isa; } * id;
typedef struct objc_selector* SEL;
typedef _Bool BOOL;
#define YES ((BOOL)1)
#define NO ((BOOL)0)
#define nil ((void*)0)
typedef unsigned long NSUInteger;
typedef long NSInteger;

__attribute__((objc_root_class)) @interface NSObject { Class isa; }
- (id)retain;
- (BOOL)isEqual:(id)o;
@end
@interface NSString : NSObject
@property(readonly) NSUInteger length;
- (BOOL)hasPrefix:(NSString*)s;
- (BOOL)isEqualToString:(NSString*)s;
@end
@interface NSNumber : NSObject
+ (NSNumber*)numberWithInt:(int)v;
+ (NSNumber*)numberWithUnsignedInt:(unsigned)v;
+ (NSNumber*)numberWithBool:(BOOL)v;
@property(readonly) int intValue;
@property(readonly) double doubleValue;
@property(readonly) BOOL boolValue;
@end
@interface NSDictionary : NSObject
+ (instancetype)dictionaryWithObjects:(const id[])o forKeys:(const id[])k count:(NSUInteger)n;
- (id)objectForKeyedSubscript:(id)k;
@end
@interface NSMutableDictionary : NSDictionary
+ (instancetype)dictionaryWithDictionary:(NSDictionary*)d;
- (void)setObject:(id)v forKeyedSubscript:(id)k;
@end
@interface NSMutableData : NSObject
+ (instancetype)dataWithLength:(NSUInteger)n;
@property(readonly) const void* bytes;
@property(readonly) void* mutableBytes;
@property(readonly) NSUInteger length;
@end

typedef struct dispatch_queue_s* dispatch_queue_t;
typedef struct dispatch_semaphore_s* dispatch_semaphore_t;
#define DISPATCH_QUEUE_SERIAL ((void*)0)
#define DISPATCH_TIME_FOREVER (~0ull)
dispatch_queue_t dispatch_queue_create(const char*, void*);
void dispatch_sync(dispatch_queue_t, void (^)(void));
void dispatch_async(dispatch_queue_t, void (^)(void));
void dispatch_release(void*);
dispatch_semaphore_t dispatch_semaphore_create(long);
long dispatch_semaphore_wait(dispatch_semaphore_t, unsigned long long);
long dispatch_semaphore_signal(dispatch_semaphore_t);
