// SPDX-License-Identifier: GPL-3.0-or-later

// What AirDrop.m uses of iOS, declared for scripts/build-airdrop16.sh, which has no Apple SDK.
#pragma once
typedef struct objc_class* Class;
typedef struct objc_object { Class isa; } * id;
typedef struct objc_selector* SEL;
typedef void (*IMP)(void);
typedef _Bool BOOL;
#define YES 1
#define NO 0
#define nil ((void*)0)
typedef long NSInteger;
typedef unsigned long NSUInteger;
typedef double CGFloat;
typedef struct { CGFloat x, y; } CGPoint;
typedef struct { CGFloat width, height; } CGSize;
typedef struct { CGPoint origin; CGSize size; } CGRect;
typedef struct { NSUInteger location, length; } NSRange;
#define NSNotFound ((NSUInteger)0x7fffffffffffffff)
#define NS_ENUM(type, name) enum name : type name; enum name : type
typedef struct { unsigned long state; id __unsafe_unretained* items; unsigned long* mutations; unsigned long extra[5]; } NSFastEnumerationState;

__attribute__((objc_root_class)) @interface NSObject { Class isa; }
+ (instancetype)alloc;
- (instancetype)init;
+ (Class)class;
- (BOOL)isKindOfClass:(Class)c;
@end
@protocol NSFastEnumeration
- (NSUInteger)countByEnumeratingWithState:(NSFastEnumerationState*)s objects:(id __unsafe_unretained[])o count:(NSUInteger)n;
@end
@class NSError, NSCharacterSet;
@interface NSString : NSObject
+ (instancetype)stringWithContentsOfFile:(NSString*)p encoding:(NSUInteger)e error:(NSError**)err;
+ (instancetype)stringWithFormat:(NSString*)f, ... __attribute__((format(__NSString__, 1, 2)));
@property(readonly) NSUInteger length;
@property(readonly) const char* UTF8String;
@property(readonly) const char* fileSystemRepresentation;
@property(readonly, copy) NSString *lastPathComponent, *pathExtension, *stringByDeletingPathExtension;
- (NSString*)stringByAppendingPathComponent:(NSString*)s;
- (NSString*)stringByAppendingString:(NSString*)s;
- (NSString*)substringToIndex:(NSUInteger)i;
- (NSString*)substringFromIndex:(NSUInteger)i;
- (NSRange)rangeOfString:(NSString*)s;
- (BOOL)hasPrefix:(NSString*)s;
- (BOOL)isEqualToString:(NSString*)s;
- (id)componentsSeparatedByCharactersInSet:(NSCharacterSet*)s;
@end
#define NSUTF8StringEncoding 4ul
@interface NSCharacterSet : NSObject
@property(class, readonly) NSCharacterSet* newlineCharacterSet;
@end
@interface NSArray<T> : NSObject <NSFastEnumeration>
- (BOOL)containsObject:(T)o;
@end
@interface NSDictionary<K, V> : NSObject
+ (instancetype)dictionaryWithObjects:(const id __unsafe_unretained[])o forKeys:(const id __unsafe_unretained[])k count:(NSUInteger)n;
- (V)objectForKeyedSubscript:(K)k;
@end
@interface NSMutableDictionary<K, V> : NSDictionary <K, V>
+ (instancetype)dictionary;
- (void)setObject:(V)v forKeyedSubscript:(K)k;
@end
@interface NSURL : NSObject
+ (NSURL*)fileURLWithPath:(NSString*)p;
@property(readonly, getter=isFileURL) BOOL fileURL;
@property(readonly, copy) NSString *lastPathComponent, *absoluteString;
- (BOOL)startAccessingSecurityScopedResource;
- (void)stopAccessingSecurityScopedResource;
@end
@interface NSFileManager : NSObject
@property(class, readonly, strong) NSFileManager* defaultManager;
- (BOOL)removeItemAtPath:(NSString*)p error:(NSError**)e;
- (BOOL)copyItemAtURL:(NSURL*)a toURL:(NSURL*)b error:(NSError**)e;
@end
@interface NSLock : NSObject
- (void)lock;
- (void)unlock;
@end
@protocol NSItemProviderReading
@end
@interface NSItemProvider : NSObject
@property(readonly, copy) NSArray<NSString*>* registeredTypeIdentifiers;
- (BOOL)canLoadObjectOfClass:(Class)c;
- (id)loadFileRepresentationForTypeIdentifier:(NSString*)t completionHandler:(void (^)(NSURL*, NSError*))h;
- (id)loadObjectOfClass:(Class)c completionHandler:(void (^)(id<NSItemProviderReading>, NSError*))h;
@end

struct dispatch_queue_s;
extern struct dispatch_queue_s _dispatch_main_q;
#define dispatch_get_main_queue() (&_dispatch_main_q)
#define DISPATCH_TIME_NOW 0ull
#define NSEC_PER_MSEC 1000000ull
unsigned long long dispatch_time(unsigned long long, long long);
void dispatch_after(unsigned long long, struct dispatch_queue_s*, void (^)(void));
void dispatch_async(struct dispatch_queue_s*, void (^)(void));
