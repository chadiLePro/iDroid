// SPDX-License-Identifier: GPL-3.0-or-later

// What Android says of the phone's battery, as a group of iOS 16's Settings > Battery: the page has
// no place of its own for the temperature, the voltage or the cycles. The numbers are the kernel's
// (sysctl net.idroid.battery, kernel/battery.h's Details), read each time the page makes its rows;
// what Android does not tell has no row.
//
// Loaded into Settings by ikernel (proc.cpp) on iOS 16 only. Built by scripts/build-battery16.sh
// without Apple's SDK, hence the declarations; where the page is not as expected it stays Apple's.
// Tested on the host (tests/host/battery16test.c).
typedef struct objc_class* Class;
typedef struct objc_object* id;
typedef struct objc_selector* SEL;
typedef struct objc_method* Method;
typedef void (*IMP)(void);

extern Class objc_getClass(const char*);
extern Class object_getClass(id);
extern SEL sel_registerName(const char*);
extern _Bool class_respondsToSelector(Class, SEL);
extern _Bool class_addMethod(Class, SEL, IMP, const char*);
extern IMP class_getMethodImplementation(Class, SEL);
extern Method class_getInstanceMethod(Class, SEL);
extern IMP method_setImplementation(Method, IMP);
extern int sysctlbyname(const char*, void*, unsigned long*, void*, unsigned long);

struct Details {  // kernel/battery.h's
  int percent, status, plugged, present, temperature, voltage, current, charge, cycles;
  int health, design, charge_seconds;  // -1: not known
  int full;                            // mAh, 0: not known
};

static IMP method(id object, const char* name) {
  if (!object) return 0;
  SEL sel = sel_registerName(name);
  Class of = object_getClass(object);
  return class_respondsToSelector(of, sel) ? class_getMethodImplementation(of, sel) : 0;
}
#define CALL(type, object, name, ...) \
  ((type)method((id)(object), name))((id)(object), sel_registerName(name), ##__VA_ARGS__)

static id text(const char* utf8) {
  return CALL(id (*)(id, SEL, const char*), objc_getClass("NSString"), "stringWithUTF8String:", utf8);
}

static char* put(char* at, const char* s) {
  while (*s) *at++ = *s++;
  *at = 0;
  return at;
}

// `n` in units of 1/10^decimals.
static char* put_number(char* at, long n, int decimals, char point) {
  char digits[24];
  int count = 0;
  if (n < 0) at = put(at, "-"), n = -n;
  do {
    digits[count++] = (char)('0' + n % 10);
    n /= 10;
    if (count == decimals) digits[count++] = point;
  } while (n || (decimals && count <= decimals + 1));
  while (count) *at++ = digits[--count];
  *at = 0;
  return at;
}

enum { kLevel, kState, kHealth, kCycles, kTemperature, kVoltage, kCurrent, kLeft, kFull, kDesign, kTime, kRows };

// Its name and value; 0: Android does not tell it.
static int row(const struct Details* d, int which, int french, const char** name, char value[96]) {
  const char point = french ? ',' : '.';
  const char* percent = french ? "\u00a0%" : "%";
  switch (which) {
    case kLevel:
      *name = french ? "Niveau" : "Level";
      put(put_number(value, d->percent, 0, point), percent);
      return 1;
    case kState: {
      *name = french ? "État" : "State";
      const char* source = d->plugged & 1 ? (french ? " (secteur)" : " (power adapter)") : d->plugged & 2 ? " (USB)"
                           : d->plugged & 4 ? (french ? " (sans fil)" : " (wireless)") : "";
      const char* state = d->status == 2 ? (french ? "En charge" : "Charging")
                          : d->status == 5 ? (french ? "Chargée" : "Full")
                          : d->plugged ? (french ? "Branché, ne charge pas" : "Plugged in, not charging")
                                       : (french ? "Sur batterie" : "On battery");
      put(put(value, state), source);
      return 1;
    }
    case kHealth:
      *name = french ? "Santé (Samsung)" : "Health (Samsung)";
      if (d->health < 0) return 0;
      put(put_number(value, d->health, 0, point), percent);
      return 1;
    case kCycles:
      *name = french ? "Cycles de charge" : "Charge cycles";
      if (d->cycles <= 0) return 0;  // Android's 0 is of a phone that does not count them
      put_number(value, d->cycles, 0, point);
      return 1;
    case kTemperature:
      *name = french ? "Température" : "Temperature";
      if (d->temperature == 0) return 0;
      put(put_number(value, d->temperature, 1, point), "\u00a0°C");
      return 1;
    case kVoltage:
      *name = french ? "Tension" : "Voltage";
      if (d->voltage <= 0) return 0;
      put(put_number(value, d->voltage, 3, point), "\u00a0V");
      return 1;
    case kCurrent:
      *name = french ? "Courant" : "Current";
      if (d->current == 0) return 0;
      put(put_number(d->current > 0 ? put(value, "+") : value, d->current, 0, point), "\u00a0mA");
      return 1;
    case kLeft:
      *name = french ? "Charge restante" : "Charge left";
      if (d->charge < 0) return 0;
      put(put_number(value, d->charge, 0, point), "\u00a0mAh");
      return 1;
    case kFull:
      *name = french ? "Charge complète (estimée)" : "Full charge (estimated)";
      if (d->full <= 0) return 0;
      put(put_number(value, d->full, 0, point), "\u00a0mAh");
      return 1;
    case kDesign:
      *name = french ? "Capacité d’origine" : "Design capacity";
      if (d->design <= 0) return 0;
      put(put_number(value, d->design, 0, point), "\u00a0mAh");
      return 1;
    case kTime: {
      *name = french ? "Chargée dans" : "Full in";
      if (d->status != 2 || d->charge_seconds <= 0) return 0;
      const int minutes = (d->charge_seconds + 59) / 60;
      char* at = value;
      if (minutes >= 60) at = put(put_number(at, minutes / 60, 0, point), "\u00a0h ");
      put(put_number(at, minutes % 60, 0, point), "\u00a0min");
      return 1;
    }
  }
  return 0;
}

static int is_french(void) {
  id locale = (id)objc_getClass("NSLocale");
  if (!method(locale, "preferredLanguages")) return 0;
  id all = CALL(id (*)(id, SEL), locale, "preferredLanguages");
  if (!method(all, "firstObject")) return 0;
  id first = CALL(id (*)(id, SEL), all, "firstObject");
  return method(first, "hasPrefix:") && CALL(_Bool (*)(id, SEL, id), first, "hasPrefix:", text("fr"));
}

static const char kValue[] = "idroidValue", kGetter[] = "idroidBatteryValue:";
static id value_of(id self, SEL sel, id specifier) {
  (void)self, (void)sel;
  return CALL(id (*)(id, SEL, id), specifier, "propertyForKey:", text(kValue));
}

static id (*health_rows)(id, SEL);
static id with_samsung(id self, SEL sel) {
  id was = health_rows(self, sel);
  struct Details d;
  unsigned long size = sizeof d;
  if (sysctlbyname("net.idroid.battery", &d, &size, 0, 0) != 0 || size != sizeof d) return was;
  id specifier = (id)objc_getClass("PSSpecifier"), array = (id)objc_getClass("NSMutableArray");
  if (!method(array, "array") || !method(specifier, "groupSpecifierWithID:name:") ||
      !method(specifier, "preferenceSpecifierNamed:target:set:get:detail:cell:edit:"))
    return was;
  const int french = is_french();
  id all = CALL(id (*)(id, SEL), array, "array");
  if (was) CALL(void (*)(id, SEL, id), all, "addObjectsFromArray:", was);
  id group = CALL(id (*)(id, SEL, id, id), specifier, "groupSpecifierWithID:name:", text("IDROID_SAMSUNG_BATTERY"),
                  text(french ? "Batterie Samsung" : "Samsung battery"));
  if (!group) return was;
  CALL(void (*)(id, SEL, id), all, "addObject:", group);
  for (int i = 0; i < kRows; ++i) {
    const char* name = 0;
    char value[96];
    if (!row(&d, i, french, &name, value)) continue;
    id made = CALL(id (*)(id, SEL, id, id, SEL, SEL, Class, long, Class), specifier,
                   "preferenceSpecifierNamed:target:set:get:detail:cell:edit:", text(name), self, (SEL)0,
                   sel_registerName(kGetter), (Class)0, 4 /* PSTitleValueCell */, (Class)0);
    if (!method(made, "setProperty:forKey:") || !method(made, "propertyForKey:")) return was;
    CALL(void (*)(id, SEL, id, id), made, "setProperty:forKey:", text(value), text(kValue));
    CALL(void (*)(id, SEL, id), all, "addObject:", made);
  }
  return all;
}

// Settings loads the Battery page's bundle when the user opens it: by then its class is there.
static id (*list_init)(id, SEL);
static id list_made(id self, SEL sel) {
  static int done;
  if (!done) {
    Class page = objc_getClass("BatteryUIController");
    Method rows = page ? class_getInstanceMethod(page, sel_registerName("setUpBatteryHealthSpecifiers")) : 0;
    if (page) done = 1;
    if (rows && class_addMethod(page, sel_registerName(kGetter), (IMP)value_of, "@@:@"))
      health_rows = (id (*)(id, SEL))method_setImplementation(rows, (IMP)with_samsung);
  }
  return list_init(self, sel);
}

__attribute__((constructor)) static void install(void) {
  Class list = objc_getClass("PSListController");
  Method m = list ? class_getInstanceMethod(list, sel_registerName("init")) : 0;
  if (!m) return;
  list_init = (id (*)(id, SEL))class_getMethodImplementation(list, sel_registerName("init"));
  method_setImplementation(m, (IMP)list_made);
}
