// SPDX-License-Identifier: GPL-3.0-or-later

// guest/dialer/Dialer16.c against a made-up Objective-C runtime of the few classes it touches.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define constructor used  // installed by the test
#include "../../guest/dialer/Dialer16.c"
#undef constructor

struct objc_method { const char* name; IMP imp; };
struct objc_class { Class isa; const char* name; struct objc_method methods[8]; };
struct objc_object { Class isa; const char* text; id a, b; int flag; id keys[4], values[4]; int count; };

static int failures, dials, originals, done_a, done_b, done_calls, refuse;
static char dialed[80], reported[3];

static void check(int ok, const char* what) {
  printf("%s: %s\n", what, ok ? "ok" : "FAILED");
  failures += !ok;
}

int sysctlbyname(const char* name, void* old, unsigned long* size, void* value, unsigned long n) {
  if (strcmp(name, "net.idroid.dial") || old || size || n >= sizeof dialed) abort();
  if (n == 2 && (*(char*)value == 'H' || *(char*)value == 'F')) {
    memcpy(reported, value, 2);
    return 0;
  }
  if (refuse) return -1;
  ++dials;
  memcpy(dialed, value, n);
  dialed[n] = 0;
  return 0;
}

static id new(Class c) { id o = calloc(1, sizeof *o); o->isa = c; return o; }
#define M(sel, f) {sel, (IMP)(f)}
#define CLASS(n, ...) static struct objc_class n##Meta; static struct objc_class n = {.isa = &n##Meta, .name = #n, .methods = {__VA_ARGS__}}

static const char* utf8(id o, SEL s) { (void)s; return o->text; }
CLASS(NSString, M("UTF8String", utf8));
static id string(const char* s) { id o = new(&NSString); o->text = s; return o; }
static id make(id c, SEL s, const char* t) { (void)c, (void)s; return string(t); }
static struct objc_class NSStringMeta = {.methods = {M("stringWithUTF8String:", make)}};

static id value_for(id d, SEL s, id key) {
  (void)s;
  for (int i = 0; i < d->count; ++i) if (!strcmp(d->keys[i]->text, key->text)) return d->values[i];
  return 0;
}
static void put(id d, SEL s, id value, id key) { (void)s; d->keys[d->count] = key; d->values[d->count++] = value; }
static void put_all(id d, SEL s, id from) { for (int i = 0; i < from->count; ++i) put(d, s, from->values[i], from->keys[i]); }
CLASS(NSMutableDictionary, M("objectForKey:", value_for), M("setObject:forKey:", put), M("addEntriesFromDictionary:", put_all));
static id dictionary(id c, SEL s) { (void)c, (void)s; return new(&NSMutableDictionary); }
static struct objc_class NSMutableDictionaryMeta = {.methods = {M("dictionary", dictionary)}};

static Bool8 flag(id o, SEL s) { (void)s; return (Bool8)o->flag; }
CLASS(Provider, M("isTelephonyProvider", flag));
static id provider(int telephony) { id p = new(&Provider); p->flag = telephony; return p; }

static unsigned long array_count(id o, SEL s) { (void)s; return (unsigned long)o->count; }
static id array_at(id o, SEL s, unsigned long i) { (void)s; return o->values[i]; }
CLASS(Array, M("count", array_count), M("objectAtIndex:", array_at));
static id by_identifier(id o, SEL s) { (void)s; return o->a; }
CLASS(TUCallProviderManager, M("providersByIdentifier", by_identifier));
static id defaults(id c, SEL s) {
  (void)c, (void)s;
  id a = new(&Array);
  a->values[a->count++] = provider(0);
  a->values[a->count++] = provider(1);
  return a;
}
static struct objc_class TUCallProviderManagerMeta = {.methods = {M("defaultProviders", defaults)}};

static id first(id o, SEL s) { (void)s; return o->a; }
static id second(id o, SEL s) { (void)s; return o->b; }
CLASS(TUDialRequest, M("provider", first), M("handle", second));
CLASS(Handle, M("value", first));
CLASS(Url, M("absoluteString", first));
static id request(int telephony, const char* number) {
  id r = new(&TUDialRequest);
  r->a = provider(telephony);
  if (number) (r->b = new(&Handle))->a = string(number);
  return r;
}
static id url(const char* s) { id u = new(&Url); u->a = string(s); return u; }

static id original_dial(id o, SEL s, id r, id d) { (void)s, (void)r, (void)d; ++originals; return o; }
static void original_launch(id o, SEL s, id r, id d) { original_dial(o, s, r, d); }
CLASS(TUCallCenter, M("launchAppForDialRequest:completion:", original_launch), M("_dialWithRequest:completion:", original_dial));
static struct objc_class TUCallCenterMeta, TUDialRequestMeta, ProviderMeta, ArrayMeta, HandleMeta, UrlMeta;

static Bool8 no(id c, SEL s) { (void)c, (void)s; return 0; }
CLASS(TUCallCapabilities, M("nothing", no));
static struct objc_class TUCallCapabilitiesMeta = {.methods = {M("supportsPrimaryCalling", no), M("supportsDisplayingTelephonyCalls", no)}};

static Bool8 original_open(id o, SEL s, id u) { (void)o, (void)s, (void)u; ++originals; return 0; }
static void original_with(id o, SEL s, id u, id d) { (void)d; original_open(o, s, u); }
static void original_options(id o, SEL s, id u, id p, id d) { (void)p, (void)d; original_open(o, s, u); }
CLASS(UIApplication, M("openURL:", original_open), M("openURL:withCompletionHandler:", original_with),
      M("openURL:options:completionHandler:", original_options));
static struct objc_class UIApplicationMeta;

static Bool8 original_app(id o, SEL s, id a, id u, id p) { (void)a, (void)p; return original_open(o, s, u); }
static void original_request(id o, SEL s, id r) { original_open(o, s, r); }
CLASS(ICSApplicationDelegate, M("openDialRequest:", original_request), M("application:openURL:options:", original_app));
static struct objc_class ICSApplicationDelegateMeta;

static void original_press(id o, SEL s, id x) { original_open(o, s, x); }
static void original_perform(id o, SEL s, id p, Bool8 v, id x) { (void)p, (void)v; original_open(o, s, x); }
CLASS(DialerController, M("_callButtonPressed:", original_press), M("dialerView", first),
      M("performCallActionForCallProvider:video:senderIdentity:", original_perform));
CLASS(DialerView, M("lcdView", first));
CLASS(LcdView, M("text", first));
CLASS(PHRecentsController, M("performDialRequestForRecentCall:", original_press));
CLASS(CHRecentCall, M("serviceProvider", first), M("callerId", second));
static struct objc_class DialerControllerMeta, DialerViewMeta, LcdViewMeta, PHRecentsControllerMeta, CHRecentCallMeta;

static int in_call;
Class objc_getClass(const char* n) {
  Class all[] = {&NSString, &NSMutableDictionary, &TUCallProviderManager, &TUDialRequest, &TUCallCenter,
                 &TUCallCapabilities, in_call ? &ICSApplicationDelegate : &UIApplication,
                 in_call ? &UIApplication : &DialerController, in_call ? &UIApplication : &PHRecentsController};
  for (unsigned i = 0; i < sizeof all / sizeof *all; ++i) if (!strcmp(all[i]->name, n)) return all[i];
  return 0;
}
Class object_getClass(id o) { return o->isa; }
SEL sel_registerName(const char* n) { return (SEL)n; }
Method class_getInstanceMethod(Class c, SEL s) {
  for (int i = 0; i < 8 && c->methods[i].name; ++i) if (!strcmp(c->methods[i].name, (const char*)s)) return &c->methods[i];
  return 0;
}
_Bool class_respondsToSelector(Class c, SEL s) { return class_getInstanceMethod(c, s) != 0; }
IMP class_getMethodImplementation(Class c, SEL s) { Method m = class_getInstanceMethod(c, s); return m ? m->imp : 0; }
IMP method_setImplementation(Method m, IMP f) { IMP old = m->imp; m->imp = f; return old; }

static void done(void* block, long a, long b) { (void)block; ++done_calls; done_a = (int)a; done_b = (int)b; }
static struct Block block = {.invoke = done};
#define DONE ((id)&block)
#define SEND(type, o, name, ...) ((type)class_getMethodImplementation((o)->isa, (SEL)(name)))((o), (SEL)(name), ##__VA_ARGS__)
typedef void (*Two)(id, SEL, id, id);

static void reset(void) { dials = originals = done_calls = 0; dialed[0] = 0; }

int main(void) {
  char out[64];
  check(dialable("%2B32 (0)2/123.45.67?a=9", out, sizeof out) && !strcmp(out, "+32021234567"), "a number as it is written");
  check(dialable("1-800-FLOWERS", out, sizeof out) && !strcmp(out, "18003569377"), "letters");
  check(dialable("*#06#", out, sizeof out) && !strcmp(out, "*#06#") && !dialable("someone", out, 0), "a code");
  check(!dialable("", out, sizeof out) && !dialable(0, out, sizeof out) && !dialable("123456", out, 6), "none, or too long");

  install();
  id manager = new(&TUCallProviderManager);
  id line = string("com.apple.coretelephony"), face = string("facetime");
  id all = SEND(id (*)(id, SEL), manager, "providersByIdentifier");
  check(all && all->count == 1 && value_for(all, 0, line)->flag, "a telephone line without callservicesd");
  manager->a = new(&NSMutableDictionary);
  put(manager->a, 0, provider(0), face);
  all = SEND(id (*)(id, SEL), manager, "providersByIdentifier");
  check(all->count == 2 && value_for(all, 0, line) && value_for(all, 0, face) && manager->a->count == 1, "beside the others");
  put(manager->a, 0, provider(1), line);
  check(SEND(id (*)(id, SEL), manager, "providersByIdentifier") == manager->a, "iOS's own where there is one");
  check(SEND(Bool8 (*)(id, SEL), (id)&TUCallCapabilities, "supportsPrimaryCalling") == 1, "calls are offered");

  id app = new(&UIApplication), center = new(&TUCallCenter);
  reset();
  SEND(Two, app, "openURL:withCompletionHandler:", url("tel://%2B3221234567?x=1"), DONE);
  check(dials == 1 && !originals && done_calls == 1 && done_a == 1 && !strcmp(dialed, "+3221234567"), "the keypad's button");
  reset();
  check(SEND(Bool8 (*)(id, SEL, id), app, "openURL:", url("TEL:112")) == 1 && !strcmp(dialed, "112"), "openURL:");
  reset();
  SEND(Two, app, "openURL:withCompletionHandler:", url("https://tel.example/123"), DONE);
  SEND(Two, app, "openURL:withCompletionHandler:", url("telnet://1"), DONE);
  SEND(Two, app, "openURL:withCompletionHandler:", url("facetime://123"), DONE);
  check(!dials && originals == 3 && !done_calls, "other links are left alone");
  reset();
  SEND(Two, center, "launchAppForDialRequest:completion:", request(1, "02 123"), DONE);
  check(dials == 1 && !originals && done_calls == 1 && !done_a && !strcmp(dialed, "02123"), "a contact's number");
  reset();
  SEND(Two, center, "launchAppForDialRequest:completion:", request(0, "02 123"), DONE);
  SEND(Two, center, "launchAppForDialRequest:completion:", request(1, 0), DONE);
  check(!dials && originals == 2, "FaceTime and voicemail are left alone");
  reset();
  check(!SEND(id (*)(id, SEL, id, id), center, "_dialWithRequest:completion:", request(1, "1"), 0) && dials == 1, "without a block");
  reset();
  refuse = 1;
  SEND(Two, app, "openURL:withCompletionHandler:", url("tel:123"), DONE);
  check(originals == 1 && !done_calls, "iOS's own way where Android is not asked");
  refuse = 0;

  check(!strcmp(reported, "H?"), "the Phone app's hooks are reported");
  id keypad = new(&DialerController), lcd = new(&LcdView), recents = new(&PHRecentsController), recent = new(&CHRecentCall);
  (keypad->a = new(&DialerView))->a = lcd;
  reset();
  SEND(void (*)(id, SEL, id), keypad, "_callButtonPressed:", 0);
  check(!dials && originals == 1, "an empty keypad brings back the last number");
  lcd->a = string("0470 12 34 56");
  reset();
  SEND(void (*)(id, SEL, id), keypad, "_callButtonPressed:", 0);
  check(dials == 1 && !originals && !strcmp(dialed, "0470123456"), "the keypad's green button, with no line known");
  typedef void (*Perform)(id, SEL, id, Bool8, id);
  reset();
  SEND(Perform, keypad, "performCallActionForCallProvider:video:senderIdentity:", 0, 0, 0);
  check(dials == 1 && !originals, "its menu");
  SEND(Perform, keypad, "performCallActionForCallProvider:video:senderIdentity:", provider(0), 1, 0);
  check(dials == 1 && originals == 1, "FaceTime from the keypad is left alone");
  reset();
  refuse = 1;
  SEND(void (*)(id, SEL, id), keypad, "_callButtonPressed:", 0);
  refuse = 0;
  check(originals == 1 && !strcmp(reported, "F0"), "a number that does not get out is reported");
  recent->a = string("com.apple.Telephony");
  recent->b = string("+32 2 123");
  reset();
  SEND(void (*)(id, SEL, id), recents, "performDialRequestForRecentCall:", recent);
  check(dials == 1 && !originals && !strcmp(dialed, "+322123"), "a recent call");
  recent->a = string("com.apple.FaceTime");
  SEND(void (*)(id, SEL, id), recents, "performDialRequestForRecentCall:", recent);
  check(dials == 1 && originals == 1, "a recent FaceTime call is left alone");

  in_call = 1;
  install();
  id ics = new(&ICSApplicationDelegate);
  reset();
  check(SEND(Bool8 (*)(id, SEL, id, id, id), ics, "application:openURL:options:", 0, url("telprompt:+32-2"), 0) == 1 &&
            !strcmp(dialed, "+322") && !originals, "a link in another app");
  SEND(void (*)(id, SEL, id), ics, "openDialRequest:", request(1, "7"));
  check(dials == 2 && !strcmp(dialed, "7"), "a request");
  (void)done_b;
  return failures != 0;
}
