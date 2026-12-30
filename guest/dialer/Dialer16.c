// SPDX-License-Identifier: GPL-3.0-or-later

// iOS 16's calls go to Android's dialer: there is no modem for iOS here. What offers and starts a
// call in iOS asks callservicesd for it, which does not run, so the keypad's button did nothing.
// Here the Phone app and Contacts have TelephonyUtilities' own description of a telephone line
// again, and the number they would call goes to ikernel instead (kernel/dial.h). InCallService,
// which iOS starts for every other app's tel: link, does the same. FaceTime is left as it is.
//
// Loaded by ikernel (proc.cpp) on iOS 16 only. Built by scripts/build-dialer16.sh without Apple's
// SDK, hence the declarations; what is not where it is expected is left alone. Tested on the host
// (tests/host/dialer16test.c).
typedef signed char Bool8;
typedef struct objc_class* Class;
typedef struct objc_object* id;
typedef struct objc_selector* SEL;
typedef struct objc_method* Method;
typedef void (*IMP)(void);

extern Class objc_getClass(const char*);
extern Class object_getClass(id);
extern SEL sel_registerName(const char*);
extern _Bool class_respondsToSelector(Class, SEL);
extern IMP class_getMethodImplementation(Class, SEL);
extern Method class_getInstanceMethod(Class, SEL);
extern IMP method_setImplementation(Method, IMP);
extern int sysctlbyname(const char*, void*, unsigned long*, void*, unsigned long);

static IMP method(id object, const char* name) {
  if (!object) return 0;
  SEL sel = sel_registerName(name);
  Class of = object_getClass(object);
  return class_respondsToSelector(of, sel) ? class_getMethodImplementation(of, sel) : 0;
}
#define CALL(type, object, name, ...) \
  ((type)method((id)(object), name))((id)(object), sel_registerName(name), ##__VA_ARGS__)

static id get(id object, const char* name) { return method(object, name) ? CALL(id (*)(id, SEL), object, name) : 0; }

static const char* text(id string) {
  return method(string, "UTF8String") ? CALL(const char* (*)(id, SEL), string, "UTF8String") : 0;
}

static int hex(char c) {
  return c >= '0' && c <= '9' ? c - '0' : (c | 32) >= 'a' && (c | 32) <= 'f' ? (c | 32) - 'a' + 10 : -1;
}

// What can be dialed of a number as it is written, letters as on the keypad's keys. 0: none of it.
static unsigned long dialable(const char* s, char* out, unsigned long cap) {
  unsigned long n = 0;
  for (; s && *s && *s != '?'; ++s) {
    char c = *s;
    if (c == '%' && hex(s[1]) >= 0 && hex(s[2]) >= 0) {
      c = (char)(hex(s[1]) << 4 | hex(s[2]));
      s += 2;
    }
    if ((c | 32) >= 'a' && (c | 32) <= 'z') c = "22233344455566677778889999"[(c | 32) - 'a'];
    const int is = (c >= '0' && c <= '9') || c == '*' || c == '#' || c == ',' || c == ';' || (c == '+' && !n);
    if (!is) continue;
    if (n + 1 >= cap) return 0;  // a part of a number is another number
    out[n++] = c;
  }
  out[n] = 0;
  return n;
}

static int dial(const char* written) {
  char number[64];
  const unsigned long n = dialable(written, number, sizeof number);
  return n && sysctlbyname("net.idroid.dial", 0, 0, number, n) == 0;
}

// For ikernel's log: which of the Phone app's buttons are in hand ('H'), or that a number did not
// get out ('F'). Never the number.
static void report(char what, int bits) {
  const char record[2] = {what, (char)('0' + bits)};
  sysctlbyname("net.idroid.dial", 0, 0, (void*)record, sizeof record);
}

static int dial_url(id url) {
  const char* s = text(get(url, "absoluteString"));
  static const char kSchemes[3][20] = {"tel:", "telprompt:", "telemergencycall:"};
  for (int i = 0; s && i < 3; ++i) {
    unsigned long n = 0;
    while (kSchemes[i][n] && (s[n] | 32) == (kSchemes[i][n] | 32)) ++n;
    if (kSchemes[i][n]) continue;
    s += n;
    while (*s == '/') ++s;
    return dial(s);
  }
  return 0;
}

static int is_telephony(id provider) {
  return method(provider, "isTelephonyProvider") && CALL(Bool8 (*)(id, SEL), provider, "isTelephonyProvider");
}

static int dial_request(id request) {
  return is_telephony(get(request, "provider")) && dial(text(get(get(request, "handle"), "value")));
}

struct Block { void* isa; int flags, reserved; void (*invoke)(void*, long, long); };
static void answer(id block, long a, long b) {
  if (block) ((struct Block*)block)->invoke(block, a, b);
}

// callservicesd's list of what can call, with TelephonyUtilities' own telephone line where it is missing.
static id (*providers)(id, SEL);
static id with_telephony(id self, SEL sel) {
  id all = providers(self, sel);
  id string = (id)objc_getClass("NSString"), dictionary = (id)objc_getClass("NSMutableDictionary");
  if (!method(string, "stringWithUTF8String:") || !method(dictionary, "dictionary")) return all;
  id key = CALL(id (*)(id, SEL, const char*), string, "stringWithUTF8String:", "com.apple.coretelephony");
  if (all && (!method(all, "objectForKey:") || CALL(id (*)(id, SEL, id), all, "objectForKey:", key))) return all;
  id own = get((id)objc_getClass("TUCallProviderManager"), "defaultProviders");
  if (!method(own, "count") || !method(own, "objectAtIndex:")) return all;
  const unsigned long n = CALL(unsigned long (*)(id, SEL), own, "count");
  for (unsigned long i = 0; i < n; ++i) {
    id one = CALL(id (*)(id, SEL, unsigned long), own, "objectAtIndex:", i);
    if (!is_telephony(one)) continue;
    id with = get(dictionary, "dictionary");
    if (!method(with, "setObject:forKey:") || !method(with, "addEntriesFromDictionary:")) return all;
    if (all) CALL(void (*)(id, SEL, id), with, "addEntriesFromDictionary:", all);
    CALL(void (*)(id, SEL, id, id), with, "setObject:forKey:", one, key);
    return with;
  }
  return all;
}

static Bool8 yes(id self, SEL sel) {
  (void)self, (void)sel;
  return 1;
}

static Bool8 (*open_url)(id, SEL, id);
static Bool8 opened(id self, SEL sel, id url) { return dial_url(url) ? 1 : open_url(self, sel, url); }

static void (*open_with)(id, SEL, id, id);
static void opened_with(id self, SEL sel, id url, id done) {
  if (dial_url(url)) answer(done, 1, 0);
  else open_with(self, sel, url, done);
}

static void (*open_options)(id, SEL, id, id, id);
static void opened_options(id self, SEL sel, id url, id options, id done) {
  if (dial_url(url)) answer(done, 1, 0);
  else open_options(self, sel, url, options, done);
}

static void (*launch_app)(id, SEL, id, id);
static void launched_app(id self, SEL sel, id request, id done) {
  if (dial_request(request)) answer(done, 0, 0);  // no error
  else launch_app(self, sel, request, done);
}

static id (*dial_with)(id, SEL, id, id);
static id dialed_with(id self, SEL sel, id request, id done) {
  if (!dial_request(request)) return dial_with(self, sel, request, done);
  answer(done, 0, 0);  // no call of iOS's own
  return 0;
}

static Bool8 (*app_open)(id, SEL, id, id, id);
static Bool8 app_opened(id self, SEL sel, id app, id url, id options) {
  return dial_url(url) ? 1 : app_open(self, sel, app, url, options);
}

static void (*open_request)(id, SEL, id);
static void opened_request(id self, SEL sel, id request) {
  if (!dial_request(request)) open_request(self, sel, request);
}

// The Phone app's own buttons, before anything asks callservicesd whether the line can call.
static int is_text(id string, const char* wanted) {
  const char* s = text(string);
  while (s && *s && *s == *wanted) ++s, ++wanted;
  return s && !*s && !*wanted;
}

static int dial_typed(id controller) {
  const char* typed = text(get(get(get(controller, "dialerView"), "lcdView"), "text"));
  if (!typed || !*typed) return 0;  // the button brings back the last number
  if (dial(typed)) return 1;
  report('F', 0);
  return 0;
}

static void (*call_pressed)(id, SEL, id);
static void pressed_call(id self, SEL sel, id sender) {
  if (!dial_typed(self)) call_pressed(self, sel, sender);
}

static void (*perform_call)(id, SEL, id, Bool8, id);
static void performed_call(id self, SEL sel, id provider, Bool8 video, id identity) {
  if ((provider && !is_telephony(provider)) || !dial_typed(self)) perform_call(self, sel, provider, video, identity);
}

static void (*recent_call)(id, SEL, id);
static void called_recent(id self, SEL sel, id call) {
  if (!is_text(get(call, "serviceProvider"), "com.apple.Telephony") || !dial(text(get(call, "callerId"))))
    recent_call(self, sel, call);
}

static IMP replace(id of, const char* name, IMP with) {
  Method m = of ? class_getInstanceMethod((Class)of, sel_registerName(name)) : 0;
  return m ? method_setImplementation(m, with) : 0;
}
static id class_of(const char* name) { return (id)objc_getClass(name); }
static id meta_of(const char* name) { return class_of(name) ? (id)object_getClass(class_of(name)) : 0; }

__attribute__((constructor)) static void install(void) {
  id keypad = class_of("DialerController"), recents = class_of("PHRecentsController");
  call_pressed = (void (*)(id, SEL, id))replace(keypad, "_callButtonPressed:", (IMP)pressed_call);
  perform_call = (void (*)(id, SEL, id, Bool8, id))replace(
      keypad, "performCallActionForCallProvider:video:senderIdentity:", (IMP)performed_call);
  recent_call = (void (*)(id, SEL, id))replace(recents, "performDialRequestForRecentCall:", (IMP)called_recent);
  const int telephony = class_of("TUCallCenter") && class_of("TUDialRequest");
  report('H', (call_pressed != 0) | (perform_call != 0) << 1 | (recent_call != 0) << 2 | telephony << 3);
  if (!telephony) return;
  providers = (id (*)(id, SEL))replace(class_of("TUCallProviderManager"), "providersByIdentifier", (IMP)with_telephony);
  launch_app = (void (*)(id, SEL, id, id))replace(class_of("TUCallCenter"), "launchAppForDialRequest:completion:",
                                                  (IMP)launched_app);
  dial_with = (id (*)(id, SEL, id, id))replace(class_of("TUCallCenter"), "_dialWithRequest:completion:", (IMP)dialed_with);
  id in_call = class_of("ICSApplicationDelegate");
  if (in_call) {
    // InCallService: its own checks and alerts are about a call of iOS's own.
    open_request = (void (*)(id, SEL, id))replace(in_call, "openDialRequest:", (IMP)opened_request);
    app_open = (Bool8 (*)(id, SEL, id, id, id))replace(in_call, "application:openURL:options:", (IMP)app_opened);
    return;
  }
  replace(meta_of("TUCallCapabilities"), "supportsPrimaryCalling", (IMP)yes);
  replace(meta_of("TUCallCapabilities"), "supportsDisplayingTelephonyCalls", (IMP)yes);
  id app = class_of("UIApplication");
  open_url = (Bool8 (*)(id, SEL, id))replace(app, "openURL:", (IMP)opened);
  open_with = (void (*)(id, SEL, id, id))replace(app, "openURL:withCompletionHandler:", (IMP)opened_with);
  open_options = (void (*)(id, SEL, id, id, id))replace(app, "openURL:options:completionHandler:", (IMP)opened_options);
}
