// SPDX-License-Identifier: GPL-3.0-or-later

// iOS 16's Cellular button in Control Center and its Cellular page in Settings, for the Android
// phone's mobile data. Both ask CommCenter, the modem's daemon, which has nothing to run on here:
// this one serves its two services. com.apple.commcenter.xpc takes dictionaries whose kRequest is
// a name; com.apple.commcenter.coretelephony.xpc is an NSXPCConnection with CoreTelephony's
// protocol CTXPCServiceInterface, of which only what the two show is answered. Every other method
// is refused with ENOTSUP. The state comes from ikernel (net.idroid.cellular.settings), which has
// it from the app; a switch goes the other way, and the app has Android do it.
//
// Built by scripts/build-cellular16.sh without Apple's SDK, hence the declarations.
#include "commcenter16.h"

typedef _Bool BOOL;
#define YES 1
#define NO 0
typedef struct objc_class* Class;
typedef struct objc_object { Class isa; }* id;
typedef struct objc_selector* SEL;
typedef void (*IMP)(void);
typedef id xpc_object_t;
typedef unsigned long size_t_;

__attribute__((objc_root_class)) @interface NSObject
+ (id)alloc;
- (id)init;
- (id)retain;
- (void)release;
- (id)autorelease;
@end
@interface NSString : NSObject
+ (id)stringWithUTF8String:(const char*)s;
- (BOOL)isEqualToString:(NSString*)s;
@end
@interface NSConstantString : NSString { const char* bytes; unsigned int length; }
@end
@interface NSNumber : NSObject
+ (id)numberWithInteger:(long)v;
+ (id)numberWithBool:(BOOL)v;
@end
@interface NSArray : NSObject
+ (id)arrayWithObjects:(const id*)o count:(unsigned long)n;
- (unsigned long)count;
- (id)objectAtIndex:(unsigned long)i;
- (id)copy;
@end
@interface NSMutableArray : NSArray
- (void)addObject:(id)o;
- (void)removeObjectIdenticalTo:(id)o;
@end
@interface NSDictionary : NSObject
+ (id)dictionary;
+ (id)dictionaryWithObjects:(const id*)o forKeys:(const id*)k count:(unsigned long)n;
@end
@interface NSUUID : NSObject
- (id)initWithUUIDString:(NSString*)s;
@end
@interface NSError : NSObject
+ (id)errorWithDomain:(NSString*)d code:(long)c userInfo:(id)i;
@end
@interface NSXPCInterface : NSObject
+ (id)interfaceWithProtocol:(id)p;
@end
@interface NSXPCConnection : NSObject
- (void)setExportedInterface:(id)i;
- (void)setExportedObject:(id)o;
- (void)setRemoteObjectInterface:(id)i;
- (void)setInvalidationHandler:(void (^)(void))b;
- (id)remoteObjectProxy;
- (int)processIdentifier;
- (void)resume;
@end
@interface NSXPCListener : NSObject
- (id)initWithMachServiceName:(NSString*)s;
- (void)setDelegate:(id)d;
- (void)resume;
@end
// CoreTelephony's, found by name: nothing here links it.
@interface CTContext : NSObject
- (id)initWithUUID:(id)u andSlot:(long)s;
- (void)setLabel:(id)l;
- (void)setUserDataPreferred:(id)n;
- (void)setUserDefaultVoice:(id)n;
- (void)setIsSimPresent:(BOOL)y;
- (void)setIsSimGood:(BOOL)y;
@end
@interface CTInfo : NSObject
- (void)setSubscriptions:(id)a;
@end
@interface CTRates : NSObject
- (id)initWithRates:(id)a;
@end
@interface CTSettings : NSObject
- (void)setCellularDataEnabled:(BOOL)y;
- (void)setAirplaneModeEnabled:(BOOL)y;
- (void)setCellularDataCapable:(BOOL)y;
@end
@interface CTUsage : NSObject
- (void)setCellularHome:(uint64_t)n;
- (void)setCellularRoaming:(uint64_t)n;
@end
@interface CTUsed : NSObject
- (CTUsage*)native;
@end
@interface CTPerApp : NSObject
- (id)init:(id)name withPeriods:(unsigned long)n;
- (NSArray*)used;
@end
@interface CTDeviceUsage : NSObject
- (void)setPeriods:(unsigned long)n;
- (void)setApps:(id)a;
- (void)setUninstalledApps:(id)a;
- (void)setProxiedOnlyApps:(id)a;
- (void)setSystemServices:(id)a;
- (void)setWifiAssist:(id)a;
@end
@interface CTDescriptor : NSObject
+ (id)descriptorWithSubscriptionContext:(id)c;
@end
@interface CTStatus : NSObject
- (void)setAttached:(BOOL)y;
- (void)setCellularDataPossible:(BOOL)y;
- (void)setDataSim:(BOOL)y;
- (void)setInHomeCountry:(BOOL)y;
@end
@interface Radios : NSObject  // AppSupport's RadiosPreferences: iOS's airplane mode
- (id)initWithQueue:(void*)queue;
- (void)setDelegate:(id)d;
- (BOOL)airplaneMode;
- (void)setAirplaneModeWithoutMirroring:(BOOL)on;
- (void)refresh;
- (void)synchronize;
@end
@interface CTDelegate : NSObject
- (void)dataSettingsChanged:(id)s;
- (void)dataRoamingSettingsChanged:(id)d status:(BOOL)on;
@end

extern Class objc_getClass(const char*);
extern id objc_getProtocol(const char*);
extern void* objc_autoreleasePoolPush(void);
extern void objc_autoreleasePoolPop(void*);
extern const char* sel_getName(SEL);
extern signed char class_addMethod(Class, SEL, IMP, const char*);
extern signed char class_respondsToSelector(Class, SEL);
extern id* protocol_copyProtocolList(id, unsigned*);
struct Described { SEL name; const char* types; };
extern struct Described* protocol_copyMethodDescriptionList(id, signed char, signed char, unsigned*);
extern const char* _protocol_getMethodTypeEncoding(id, SEL, signed char, signed char);

extern xpc_object_t xpc_connection_create_mach_service(const char*, id, uint64_t);
extern void xpc_connection_set_event_handler(xpc_object_t, void (^)(xpc_object_t));
extern void xpc_connection_resume(xpc_object_t);
extern int xpc_connection_get_pid(xpc_object_t);
extern void xpc_connection_send_message(xpc_object_t, xpc_object_t);
extern const void* xpc_get_type(xpc_object_t);
extern const char _xpc_type_connection, _xpc_type_dictionary, _xpc_type_bool;
extern xpc_object_t xpc_dictionary_create_reply(xpc_object_t);
extern xpc_object_t xpc_dictionary_get_value(xpc_object_t, const char*);
extern const char* xpc_dictionary_get_string(xpc_object_t, const char*);
extern int64_t xpc_dictionary_get_int64(xpc_object_t, const char*);
extern _Bool xpc_bool_get_value(xpc_object_t);
extern void xpc_dictionary_set_bool(xpc_object_t, const char*, _Bool);
extern void xpc_dictionary_set_int64(xpc_object_t, const char*, int64_t);
extern void xpc_release(xpc_object_t);

extern void* dlopen(const char*, int);
extern int proc_pidpath(int, void*, uint32_t);
extern int sysctlbyname(const char*, void*, size_t_*, void*, size_t_);
extern int* __error(void);
extern unsigned sleep(unsigned);
extern int usleep(unsigned);
extern int unlink(const char*);
extern int strcmp(const char*, const char*);
extern int dprintf(int, const char*, ...) __attribute__((format(printf, 2, 3)));
extern void free(void*);
extern int pthread_create(void**, const void*, void* (*)(void*), void*);
extern void* dispatch_queue_create(const char*, void*);
extern void dispatch_async(void* queue, void (^)(void));
extern uint32_t notify_register_dispatch(const char*, int*, void* queue, void (^)(int));
extern uint32_t notify_get_state(int, uint64_t*);
extern void dispatch_main(void) __attribute__((noreturn));
typedef struct { uint32_t v; } os_unfair_lock;
extern void os_unfair_lock_lock(os_unfair_lock*);
extern void os_unfair_lock_unlock(os_unfair_lock*);

enum { kNotSupported = 45, kAgain = 35, kInterrupted = 4 };

struct Sim { uint8_t status, bars, type; char carrier[61]; };
struct Value { uint32_t generation; struct Sim sims[2]; };

static os_unfair_lock lock;
static struct Value value;        // under `lock`
static NSMutableArray* clients;   // Settings' connections, under `lock`
static _Atomic int smart = 1;     // "5G Auto": iOS's own choice between 4G and 5G, none of Android's

static uint32_t settings(void) {
  uint32_t now = 0;
  size_t_ size = sizeof now;
  return sysctlbyname("net.idroid.cellular.settings", &now, &size, 0, 0) == 0 ? now : 0;
}

static int command(uint32_t what, uint32_t to) {
  uint32_t now = 0, order[2] = {what, to};
  size_t_ size = sizeof now;
  const int failed = sysctlbyname("net.idroid.cellular.settings", &now, &size, order, sizeof order);
  dprintf(2, "idroid-commcenter: setting %u to %u: %s\n", what, to, failed ? "failed" : "asked Android");
  return failed;
}

static int client(int pid) {
  char path[4096] = {0};
  return proc_pidpath(pid, path, sizeof path) > 0 ? client_of(path) : 0;
}

static id refusal(void) { return [NSError errorWithDomain:@"NSPOSIXErrorDomain" code:kNotSupported userInfo:0]; }

// The network's name on the SIM card the data goes over, or on the first.
static NSString* carrier(void) {
  char name[sizeof value.sims[0].carrier];
  os_unfair_lock_lock(&lock);
  const struct Sim* s = &value.sims[!value.sims[0].type && value.sims[1].type];
  for (unsigned i = 0; i < sizeof name; ++i) name[i] = s->carrier[i];
  os_unfair_lock_unlock(&lock);
  name[sizeof name - 1] = 0;
  NSString* text = [NSString stringWithUTF8String:name];
  return text ? text : @"";
}

static CTContext* context(void) {
  NSUUID* uuid = [[[NSUUID alloc] initWithUUIDString:@"1D401D00-0000-4000-8000-000000000001"] autorelease];
  CTContext* c = [[[(id)objc_getClass("CTXPCServiceSubscriptionContext") alloc] initWithUUID:uuid andSlot:1] autorelease];
  [c setLabel:carrier()];
  [c setUserDataPreferred:[NSNumber numberWithBool:YES]];
  [c setUserDefaultVoice:[NSNumber numberWithBool:YES]];
  [c setIsSimPresent:YES];
  [c setIsSimGood:YES];
  return c;
}

struct Part { uint64_t home, roaming; };

// What one row of Settings' "System Services" used, this month and the one before.
static id used_by(NSString* name, const struct Part* parts, unsigned long periods) {
  CTPerApp* app = [[[(id)objc_getClass("CTPerAppDataUsage") alloc] init:name withPeriods:periods] autorelease];
  for (unsigned long i = 0; i < periods && i < 2 && i < [[app used] count]; ++i) {
    CTUsage* native = [(CTUsed*)[[app used] objectAtIndex:i] native];
    [native setCellularHome:parts[i].home];
    [native setCellularRoaming:parts[i].roaming];
  }
  return app;
}

@interface IDroidCellService : NSObject
@end
@implementation IDroidCellService
- (void)registerForNotifications:(id)names completion:(void (^)(id))done { (void)names; done(0); }
- (void)getSubscriptionInfo:(void (^)(id, id))done {
  if (!settings()) return done(0, refusal());
  id one = context();
  CTInfo* info = [[[(id)objc_getClass("CTXPCServiceSubscriptionInfo") alloc] init] autorelease];
  [info setSubscriptions:[NSArray arrayWithObjects:&one count:1]];
  done(info, 0);
}
- (void)getCurrentDataSubscriptionContext:(void (^)(id, id))done { done(context(), 0); }
- (void)getUserDefaultVoiceSubscriptionContext:(void (^)(id, id))done { done(context(), 0); }
- (void)getSIMStatus:(id)c completion:(void (^)(id, id))done { (void)c; done(@"kCTSIMSupportSIMStatusReady", 0); }
- (void)getShortLabel:(id)c completion:(void (^)(id, id))done { (void)c; done(carrier(), 0); }
- (void)copyOperatorName:(id)c completion:(void (^)(id, id))done { (void)c; done(carrier(), 0); }
- (void)copyLocalizedOperatorName:(id)c completion:(void (^)(id, id))done { (void)c; done(carrier(), 0); }
- (void)copyAbbreviatedOperatorName:(id)c completion:(void (^)(id, id))done { (void)c; done(carrier(), 0); }
- (void)copyCarrierBundleValueWithDefault:(id)c key:(NSString*)key bundleType:(id)type completion:(void (^)(id, id))done {
  (void)c, (void)type;
  if ([key isEqualToString:@"CarrierName"]) done(carrier(), 0);
  else done(0, refusal());
}
- (void)isEmbeddedSIMOnlyConfig:(void (^)(id, id))done { done([NSNumber numberWithBool:NO], 0); }
- (void)getDataStatus:(id)c completion:(void (^)(id, id))done {
  (void)c;
  CTStatus* s = [[[(id)objc_getClass("CTDataStatus") alloc] init] autorelease];
  const BOOL on = (settings() & kDataOn) != 0;
  [s setAttached:on];
  [s setCellularDataPossible:on];
  [s setDataSim:YES];
  [s setInHomeCountry:YES];
  done(s, 0);
}
- (void)getSupportedDataRates:(id)c completion:(void (^)(id, id))done {
  (void)c;
  id rates[] = {[NSNumber numberWithInteger:3], [NSNumber numberWithInteger:4]};
  id all = [NSArray arrayWithObjects:rates count:settings() & kSupports5G ? 2 : 1];
  done([[[(id)objc_getClass("CTSupportedMaxDataRates") alloc] initWithRates:all] autorelease], 0);
}
- (void)dataUsageForLastPeriods:(unsigned long)periods completion:(void (^)(id, id))done {
  struct Part parts[4];  // kernel/cellular.h's Usage
  size_t_ size = sizeof parts;
  if (!periods || periods > 12 || sysctlbyname("net.idroid.cellular.usage", parts, &size, 0, 0)) return done(0, refusal());
  id keys[] = {@"dev.idroid.ios", @"dev.idroid.android"};
  id rows[] = {used_by(@"iOS (iDroid)", parts, periods), used_by(@"Android", parts + 2, periods)};
  CTDeviceUsage* all = [[[(id)objc_getClass("CTDeviceDataUsage") alloc] init] autorelease];
  [all setPeriods:periods];
  [all setApps:[NSDictionary dictionary]];
  [all setUninstalledApps:[NSDictionary dictionary]];
  [all setProxiedOnlyApps:[NSDictionary dictionary]];
  [all setSystemServices:[NSDictionary dictionaryWithObjects:rows forKeys:keys count:2]];
  id none[12];
  for (unsigned long i = 0; i < periods; ++i) none[i] = [[[(id)objc_getClass("CTDataUsage") alloc] init] autorelease];
  [all setWifiAssist:[NSArray arrayWithObjects:none count:periods]];
  done(all, 0);
}
- (void)getSupports5G:(id)c completion:(void (^)(id, id))done {
  (void)c;
  done([NSNumber numberWithBool:(settings() & kSupports5G) != 0], 0);
}
- (void)getMaxDataRate:(id)c completion:(void (^)(long, id))done { (void)c; done(rate_of(settings()), 0); }
- (void)setMaxDataRate:(id)c rate:(long)rate completion:(void (^)(id))done {
  (void)c;
  done((rate == 3 || rate == 4) && !command(kSetRate, (uint32_t)rate) ? 0 : refusal());
}
- (void)smartDataMode:(id)d completion:(void (^)(BOOL, id))done { (void)d; done(smart != 0, 0); }
- (void)setSmartDataMode:(id)d enable:(BOOL)on completion:(void (^)(id))done { (void)d; smart = on; done(0); }
- (void)getInternationalDataAccess:(id)d completion:(void (^)(BOOL, id))done {
  (void)d;
  done((settings() & kRoamingOn) != 0, 0);
}
- (void)setInternationalDataAccess:(id)d status:(BOOL)on completion:(void (^)(id))done {
  (void)d;
  done(command(kSetRoaming, on) ? refusal() : 0);
}
@end

struct Block { void* isa; int flags, reserved; void (*invoke)(void*, long, long, long, long, long, long); };

// Every method of the protocol that the class does not have.
static void refuse(id self, SEL name, long a, long b, long c, long d, long e, long f) {
  (void)self;
  static _Atomic int told;
  if (told++ < 30) dprintf(2, "idroid-commcenter: not answered: %s\n", sel_getName(name));
  const long arguments[] = {a, b, c, d, e, f};
  int block, error;
  const char* types = _protocol_getMethodTypeEncoding(objc_getProtocol("CTXPCServiceInterface"), name, 1, 1);
  if (!types || !reply_block(types, &block, &error)) return;
  struct Block* reply = (struct Block*)arguments[block];
  if (!reply) return;
  long with[6] = {0};
  if (error >= 0) with[error] = (long)refusal();
  reply->invoke(reply, with[0], with[1], with[2], with[3], with[4], with[5]);
}

static void refuse_rest(Class of, id protocol, int depth) {
  unsigned n = 0;
  struct Described* methods = protocol_copyMethodDescriptionList(protocol, 1, 1, &n);
  // Not the methods it has, NSObject's among them: the protocol includes NSObject's own, and
  // class_addMethod would put `refuse` in the place of retain, class or respondsToSelector:.
  for (unsigned i = 0; i < n; ++i)
    if (!class_respondsToSelector(of, methods[i].name))
      class_addMethod(of, methods[i].name, (IMP)refuse, methods[i].types);
  free(methods);
  id* others = protocol_copyProtocolList(protocol, &n);
  for (unsigned i = 0; i < n && depth < 4; ++i) refuse_rest(of, others[i], depth + 1);
  free(others);
}

// For a program that is given nothing: every method refuses, which ends no connection.
@interface IDroidCellRefuser : NSObject
@end
@implementation IDroidCellRefuser
- (void)registerForNotifications:(id)names completion:(void (^)(id))done { (void)names; done(0); }
@end

@interface IDroidCellListener : NSObject
@end
@implementation IDroidCellListener
- (BOOL)listener:(id)listener shouldAcceptNewConnection:(NSXPCConnection*)connection {
  (void)listener;
  const BOOL shown = client([connection processIdentifier]) == 1;
  [connection setExportedInterface:[NSXPCInterface interfaceWithProtocol:objc_getProtocol("CTXPCServiceInterface")]];
  [connection setRemoteObjectInterface:
      [NSXPCInterface interfaceWithProtocol:objc_getProtocol("CoreTelephonyClientDelegateProxyInterface")]];
  id object = shown ? [[IDroidCellService alloc] init] : [[IDroidCellRefuser alloc] init];
  [connection setExportedObject:object];
  [object release];
  if (shown) {
    os_unfair_lock_lock(&lock);
    [clients addObject:connection];
    os_unfair_lock_unlock(&lock);
    __unsafe_unretained NSXPCConnection* it = connection;  // `clients` holds it until here
    [connection setInvalidationHandler:^{
      os_unfair_lock_lock(&lock);
      [it retain];
      [clients removeObjectIdenticalTo:it];
      os_unfair_lock_unlock(&lock);
      [it autorelease];
    }];
  }
  static _Atomic int told;
  if (told++ < 10) dprintf(2, "idroid-commcenter: pid %d connected%s\n", [connection processIdentifier], shown ? " (Settings)" : "");
  [connection resume];
  return YES;
}
@end

static void answer(xpc_object_t from, xpc_object_t message) {
  const char* request = xpc_dictionary_get_string(message, "kRequest");
  xpc_object_t reply = xpc_dictionary_create_reply(message);
  const uint32_t now = client(xpc_connection_get_pid(from)) ? settings() : 0;
  int known = 0;
  if (now && request && !strcmp(request, "kPacketGetProperty")) {
    const struct { const char* key; _Bool is; } all[] = {
        {"kEnableCellularData", now & kDataOn}, {"kCellularDataEnabled", now & kDataOn},
        {"kCellularDataCapable", 1}, {"kAirplaneMode", (now & kAirplaneOn) != 0}, {"kRadioModuleIsDead", 0}};
    for (unsigned i = 0; reply && i < sizeof all / sizeof *all; ++i)
      if (xpc_dictionary_get_value(message, all[i].key)) xpc_dictionary_set_bool(reply, all[i].key, all[i].is), known = 1;
  } else if (now && request && !strcmp(request, "kPacketSetPropertyWithReply")) {
    xpc_object_t to = xpc_dictionary_get_value(message, "kEnableCellularData");
    if (to)
      known = !command(kSetData, xpc_get_type(to) == &_xpc_type_bool
                                     ? xpc_bool_get_value(to) : xpc_dictionary_get_int64(message, "kEnableCellularData") != 0);
  }
  if (!reply) return;
  if (!known) xpc_dictionary_set_int64(reply, "kPosixError", kNotSupported);
  xpc_connection_send_message(from, reply);
  xpc_release(reply);
}

static void* watch_sims(void* unused) {
  uint32_t seen = 0;
  for (;;) {
    struct Value next;
    size_t_ size = sizeof next;
    if (sysctlbyname("net.idroid.cellular", &next, &size, &seen, sizeof seen) == 0) {
      seen = next.generation;
      os_unfair_lock_lock(&lock);
      value = next;
      os_unfair_lock_unlock(&lock);
    } else if (*__error() != kAgain && *__error() != kInterrupted) {
      return unused;
    }
  }
}

// iOS keeps its airplane mode in a preference that Control Center, Settings, wifid and bluetoothd
// share. Here it is Android's: Android's own is written there, and what the user picks in iOS is
// asked of Android. Where Android does not do it, its next record puts iOS's switch back.
static void* radio_queue;
static Radios* radios;  // on `radio_queue`, as the next
static int airplane_told;

static BOOL shown_airplane(void) {
  [radios synchronize];
  [radios refresh];
  return [radios airplaneMode];
}

static void show_airplane(uint32_t now) {
  if (!radios || !(now & kKnown)) return;
  const BOOL on = (now & kAirplaneOn) != 0;
  if (!shown_airplane() != !on) {
    [radios setAirplaneModeWithoutMirroring:on];
    dprintf(2, "idroid-commcenter: airplane mode %s from Android%s\n", on ? "on" : "off",
            !shown_airplane() == !on ? "" : ": not kept");
  }
  airplane_told = 1;
}

@interface IDroidAirplane : NSObject
@end
@implementation IDroidAirplane
- (void)airplaneModeChanged {
  const BOOL on = shown_airplane();
  const uint32_t now = settings();
  if (!picked_airplane(now, airplane_told, on)) return;
  const int failed = command(kSetAirplane, on);
  dprintf(2, "idroid-commcenter: airplane mode %s from iOS%s\n", on ? "on" : "off", failed ? ": refused" : "");
  if (failed) show_airplane(now);
}
@end

static void follow_airplane(uint32_t now) {
  dispatch_async(radio_queue, ^{
    void* pool = objc_autoreleasePoolPush();
    show_airplane(now);
    objc_autoreleasePoolPop(pool);
  });
}

static void start_airplane(void) {
  radio_queue = dispatch_queue_create("dev.idroid.airplane", 0);
  dlopen("/System/Library/PrivateFrameworks/AppSupport.framework/AppSupport", 2);
  radios = [(id)objc_getClass("RadiosPreferences") alloc];
  radios = [radios initWithQueue:radio_queue];
  [radios setDelegate:[[IDroidAirplane alloc] init]];
  if (!radios) dprintf(2, "idroid-commcenter: no airplane mode\n");
}

// Android's battery saver follows iOS's Low Power Mode: powerd posts each change with its state.
static void start_low_power(void) {
  static int token;
  static uint64_t shown;
  if (notify_register_dispatch("com.apple.system.lowpowermode", &token, radio_queue, ^(int it) {
        uint64_t now = 0;
        if (notify_get_state(it, &now) || !now == !shown) return;
        shown = now;
        command(kSetLowPower, now != 0);
      }) == 0)
    notify_get_state(token, &shown);
}

// Settings keeps what it read until it is told of a change, its own ones too.
static void* watch_settings(void* unused) {
  uint32_t seen = settings();
  follow_airplane(seen);
  for (;;) {
    uint32_t next = 0, order[2] = {kWaitChange, seen};
    size_t_ size = sizeof next;
    if (sysctlbyname("net.idroid.cellular.settings", &next, &size, order, sizeof order) != 0) {
      if (*__error() != kAgain && *__error() != kInterrupted) return unused;
      continue;
    }
    if (next == seen) continue;
    seen = next;
    follow_airplane(next);
    void* pool = objc_autoreleasePoolPush();
    os_unfair_lock_lock(&lock);
    NSArray* all = [[clients copy] autorelease];
    os_unfair_lock_unlock(&lock);
    CTSettings* s = [[[(id)objc_getClass("CTDataSettings") alloc] init] autorelease];
    [s setCellularDataEnabled:(next & kDataOn) != 0];
    [s setAirplaneModeEnabled:(next & kAirplaneOn) != 0];
    [s setCellularDataCapable:YES];
    id descriptor = [(id)objc_getClass("CTServiceDescriptor") descriptorWithSubscriptionContext:context()];
    for (unsigned long i = 0; i < [all count]; ++i) {
      CTDelegate* to = [(NSXPCConnection*)[all objectAtIndex:i] remoteObjectProxy];
      [to dataSettingsChanged:s];
      [to dataRoamingSettingsChanged:descriptor status:(next & kRoamingOn) != 0];
    }
    objc_autoreleasePoolPop(pool);
  }
}

// fwprep leaves this job out of the next start where the file is still there after two: a service
// that ends as it starts keeps every program that asks it waiting.
static void* settled(void* unused) {
  sleep(20);
  unlink("/private/var/db/idroid-commcenter.tries");
  return unused;
}

int main(void) {
  void* pool = objc_autoreleasePoolPush();
  if (!dlopen("/System/Library/Frameworks/CoreTelephony.framework/CoreTelephony", 2) ||
      !objc_getProtocol("CTXPCServiceInterface") || !objc_getProtocol("CoreTelephonyClientDelegateProxyInterface")) {
    dprintf(2, "idroid-commcenter: no CoreTelephony\n");
    return 0;
  }
  clients = [[NSMutableArray alloc] init];
  refuse_rest(objc_getClass("IDroidCellService"), objc_getProtocol("CTXPCServiceInterface"), 0);
  refuse_rest(objc_getClass("IDroidCellRefuser"), objc_getProtocol("CTXPCServiceInterface"), 0);
  start_airplane();
  start_low_power();
  void* thread;
  pthread_create(&thread, 0, watch_sims, 0);
  pthread_create(&thread, 0, watch_settings, 0);
  for (int i = 0; i < 20; ++i) {  // the first report is there at once, where there is one
    os_unfair_lock_lock(&lock);
    const int have = value.generation != 0;
    os_unfair_lock_unlock(&lock);
    if (have) break;
    usleep(10000);
  }

  xpc_object_t old = xpc_connection_create_mach_service("com.apple.commcenter.xpc", 0, 1);
  xpc_connection_set_event_handler(old, ^(xpc_object_t peer) {
    if (xpc_get_type(peer) != &_xpc_type_connection) return;
    xpc_connection_set_event_handler(peer, ^(xpc_object_t message) {
      if (xpc_get_type(message) != &_xpc_type_dictionary) return;
      void* inner = objc_autoreleasePoolPush();
      answer(peer, message);
      objc_autoreleasePoolPop(inner);
    });
    xpc_connection_resume(peer);
  });
  xpc_connection_resume(old);
  NSXPCListener* listener = [[NSXPCListener alloc] initWithMachServiceName:@"com.apple.commcenter.coretelephony.xpc"];
  [listener setDelegate:[[IDroidCellListener alloc] init]];
  [listener resume];
  pthread_create(&thread, 0, settled, 0);
  dprintf(2, "idroid-commcenter: serving, settings %#x\n", settings());
  objc_autoreleasePoolPop(pool);
  dispatch_main();
}
