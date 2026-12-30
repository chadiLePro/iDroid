// SPDX-License-Identifier: GPL-3.0-or-later

// guest/panel/Battery16.c against a made-up Objective-C runtime of the few classes it touches.
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define constructor used  // installed by the test
#include "../../guest/panel/Battery16.c"
#undef constructor

struct objc_method { const char* name; IMP imp; };
struct objc_class { const char* name; struct objc_method methods[8]; Class meta; };
struct objc_object { Class isa; const char* text; id items[32]; int count; id name, value; };

static id make(Class c) { id o = calloc(1, sizeof *o); o->isa = c; return o; }
#define M(sel, f) {sel, (IMP)(f)}
static struct objc_class String, Array, Specifier, Page;
static id string(id c, SEL s, const char* t) { (void)c, (void)s; id o = make(&String); o->text = strdup(t); return o; }
static _Bool hasPrefix(id o, SEL s, id p) { (void)s; return !strncmp(o->text, p->text, strlen(p->text)); }
static id array(id c, SEL s) { (void)c, (void)s; return make(&Array); }
static void add(id o, SEL s, id x) { (void)s; assert(o->count < 32); o->items[o->count++] = x; }
static void addAll(id o, SEL s, id from) { for (int i = 0; i < from->count; ++i) add(o, s, from->items[i]); }
static id first(id o, SEL s) { (void)s; return o->count ? o->items[0] : 0; }
static const char* language = "fr-BE";
static id languages(id c, SEL s) { (void)c; id a = array(0, s); add(a, s, string(0, s, language)); return a; }
static id group(id c, SEL s, id ident, id name) { (void)c, (void)s, (void)ident; id o = make(&Specifier); o->name = name; return o; }
static id row_made(id c, SEL s, id name, id target, SEL set, SEL get, Class detail, long cell, Class edit) {
  (void)c, (void)s, (void)detail, (void)edit;
  assert(target && target->isa == &Page && !set && cell == 4 && !strcmp((const char*)get, "idroidBatteryValue:"));
  id o = make(&Specifier); o->name = name; return o;
}
static void setProperty(id o, SEL s, id v, id k) { (void)s; assert(!strcmp(k->text, "idroidValue")); o->value = v; }
static id property(id o, SEL s, id k) { (void)s; assert(!strcmp(k->text, "idroidValue")); return o->value; }
static id apples(id o, SEL s) { (void)o; id a = array(0, s); add(a, s, make(&Specifier)); return a; }
static int inits;
static id init(id o, SEL s) { (void)s; ++inits; return o; }
static struct objc_class StringMeta = {.methods = {M("stringWithUTF8String:", string)}};
static struct objc_class ArrayMeta = {.methods = {M("array", array)}};
static struct objc_class SpecifierMeta = {.methods = {M("groupSpecifierWithID:name:", group),
    M("preferenceSpecifierNamed:target:set:get:detail:cell:edit:", row_made)}};
static struct objc_class LocaleMeta = {.methods = {M("preferredLanguages", languages)}};
static struct objc_class String = {.name = "NSString", .meta = &StringMeta, .methods = {M("hasPrefix:", hasPrefix)}};
static struct objc_class Array = {.name = "NSMutableArray", .meta = &ArrayMeta,
    .methods = {M("addObject:", add), M("addObjectsFromArray:", addAll), M("firstObject", first)}};
static struct objc_class Specifier = {.name = "PSSpecifier", .meta = &SpecifierMeta,
    .methods = {M("setProperty:forKey:", setProperty), M("propertyForKey:", property)}};
static struct objc_class Locale = {.name = "NSLocale", .meta = &LocaleMeta};
static struct objc_class List = {.name = "PSListController", .methods = {M("init", init)}};
static struct objc_class Page = {.name = "BatteryUIController", .methods = {M("setUpBatteryHealthSpecifiers", apples)}};
static Class classes[] = {&String, &Array, &Specifier, &Locale, &List, &Page};
static int loaded;  // the Battery page's bundle

Class objc_getClass(const char* n) {
  for (int i = 0; i < 5 + loaded; ++i) if (!strcmp(classes[i]->name, n)) return classes[i];
  return 0;
}
Class object_getClass(id o) {
  for (int i = 0; i < 6; ++i) if ((id)classes[i] == o) return classes[i]->meta;
  return o->isa;
}
SEL sel_registerName(const char* n) { return (SEL)n; }
Method class_getInstanceMethod(Class c, SEL s) {
  for (int i = 0; i < 8 && c && c->methods[i].name; ++i) if (!strcmp(c->methods[i].name, (const char*)s)) return &c->methods[i];
  return 0;
}
_Bool class_respondsToSelector(Class c, SEL s) { return class_getInstanceMethod(c, s) != 0; }
IMP class_getMethodImplementation(Class c, SEL s) { return class_getInstanceMethod(c, s)->imp; }
IMP method_setImplementation(Method m, IMP i) { IMP was = m->imp; m->imp = i; return was; }
_Bool class_addMethod(Class c, SEL s, IMP i, const char* t) {
  (void)t;
  int n = 0;
  while (c->methods[n].name) ++n;
  c->methods[n] = (struct objc_method){(const char*)s, i};
  return 1;
}
static struct Details now;
static int known;
int sysctlbyname(const char* n, void* to, unsigned long* size, void* from, unsigned long len) {
  assert(!strcmp(n, "net.idroid.battery") && *size == 52 && !from && !len);
  if (!known) return -1;
  memcpy(to, &now, sizeof now);
  return 0;
}

static id rows(id page) { return ((id (*)(id, SEL))method(page, "setUpBatteryHealthSpecifiers"))(page, 0); }
static const char* shown(id page, id all, const char* name) {
  for (int i = 0; i < all->count; ++i)
    if (all->items[i]->name && !strcmp(all->items[i]->name->text, name))
      return ((id (*)(id, SEL, id))method(page, kGetter))(page, 0, all->items[i])->text;
  return 0;
}
static void same(const char* a, const char* b) {
  if (a && !strcmp(a, b)) return;
  printf("battery16test: %s for %s\n", a ? a : "nothing", b);
  exit(1);
}

int main(void) {
  install();
  id list = make(&List), page = make(&Page);
  ((id (*)(id, SEL))method(list, "init"))(list, 0);  // another page, before the bundle
  assert(inits == 1 && rows(page)->count == 1);
  loaded = 1;
  ((id (*)(id, SEL))method(list, "init"))(list, 0);
  ((id (*)(id, SEL))method(list, "init"))(list, 0);
  assert(inits == 3);
  assert(rows(page)->count == 1);  // no reading yet: Apple's rows alone
  known = 1;
  now = (struct Details){56, 2, 1, 1, 312, 4079, 1006, 2665, 250, 100, 4900, 3700, 4758};
  id all = rows(page);
  assert(all->count == 1 + 1 + kRows);
  same(all->items[1]->name->text, "Batterie Samsung");
  same(shown(page, all, "Niveau"), "56\u00a0%");
  same(shown(page, all, "État"), "En charge (secteur)");
  same(shown(page, all, "Santé (Samsung)"), "100\u00a0%");
  same(shown(page, all, "Cycles de charge"), "250");
  same(shown(page, all, "Température"), "31,2\u00a0°C");
  same(shown(page, all, "Tension"), "4,079\u00a0V");
  same(shown(page, all, "Courant"), "+1006\u00a0mA");
  same(shown(page, all, "Chargée dans"), "1\u00a0h 2\u00a0min");
  language = "en-US";
  now = (struct Details){5, 3, 0, 1, -5, 3050, -2034, -1, 0, -1, -1, -1, 0};
  all = rows(page);
  assert(all->count == 1 + 1 + 5);  // what Android does not tell has no row
  same(shown(page, all, "State"), "On battery");
  same(shown(page, all, "Temperature"), "-0.5\u00a0°C");
  same(shown(page, all, "Voltage"), "3.050\u00a0V");
  same(shown(page, all, "Current"), "-2034\u00a0mA");
  assert(!shown(page, all, "Health (Samsung)") && !shown(page, all, "Charge cycles"));
  puts("battery16test: ok");
  return 0;
}
