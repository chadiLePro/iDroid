// SPDX-License-Identifier: GPL-3.0-or-later

// guest/panel/Parallax16.c against a made-up Objective-C runtime of the few classes it touches.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define constructor used  // installed by the test
#include "../../guest/panel/Parallax16.c"
#undef constructor

struct objc_method { const char* name; IMP imp; };
struct objc_ivar { int slot; };
struct objc_class { const char* name; Class super; struct objc_method methods[12]; const char* ivars[3]; Class meta; };
struct objc_object {
  Class isa;
  id ivars[3];
  id superview, subviews[4], associated;
  int count, effects;
  double least[2], most[2];  // of the effects, by axis
  long axis;
  double number;
  const char* text;
  Affine transform;
  Rect bounds;
};

static id new(Class c) {
  id o = calloc(1, sizeof *o);
  o->isa = c;
  o->transform = (Affine){1, 0, 0, 1, 0, 0};
  return o;
}
#define M(sel, f) {sel, (IMP)(f)}
static Affine transform(id o, SEL s) { (void)s; return o->transform; }
static void setTransform(id o, SEL s, Affine t) { (void)s; o->transform = t; }
static Rect bounds(id o, SEL s) { (void)s; return o->bounds; }
static void setFrame(id o, SEL s, Rect f) {  // as UIView: the bounds are the frame's before the transform
  (void)s;
  o->bounds = (Rect){0, 0, f.w / o->transform.a, f.h / o->transform.d};
}
static id superview(id o, SEL s) { (void)s; return o->superview; }
static id subviews(id o, SEL s) { (void)s; return o; }
static unsigned long count(id o, SEL s) { (void)s; return (unsigned long)o->count; }
static id at(id o, SEL s, unsigned long i) { (void)s; return o->subviews[i]; }
static void addEffect(id o, SEL s, id e) {
  (void)s;
  ++o->effects;
  o->least[e->axis] = e->least[0];
  o->most[e->axis] = e->most[0];
}
static struct objc_class View = {.name = "UIView", .methods = {M("transform", transform), M("setTransform:", setTransform),
    M("bounds", bounds), M("setFrame:", setFrame), M("superview", superview), M("addMotionEffect:", addEffect),
    M("subviews", subviews), M("count", count), M("objectAtIndex:", at)}};

static struct objc_class Effect, String, Number;
static id effectAlloc(id c, SEL s) { (void)c; (void)s; return new(&Effect); }
static id effectInit(id o, SEL s, id key, long axis) {
  (void)s;
  o->axis = axis;
  if (strcmp(key->text, axis ? "center.y" : "center.x") != 0) abort();
  return o;
}
static void setLeast(id o, SEL s, id n) { (void)s; o->least[0] = n->number; }
static void setMost(id o, SEL s, id n) { (void)s; o->most[0] = n->number; }
static void release(id o, SEL s) { (void)o; (void)s; }
static id string(id c, SEL s, const char* t) { (void)c; (void)s; id o = new(&String); o->text = t; return o; }
static id number(id c, SEL s, double v) { (void)c; (void)s; id o = new(&Number); o->number = v; return o; }
static struct objc_class EffectMeta = {.methods = {M("alloc", effectAlloc)}};
static struct objc_class StringMeta = {.methods = {M("stringWithUTF8String:", string)}};
static struct objc_class NumberMeta = {.methods = {M("numberWithDouble:", number)}};
static struct objc_class Effect = {.name = "UIInterpolatingMotionEffect", .meta = &EffectMeta, .methods = {
    M("initWithKeyPath:type:", effectInit), M("setMinimumRelativeValue:", setLeast),
    M("setMaximumRelativeValue:", setMost), M("release", release)}};
static struct objc_class String = {.name = "NSString", .meta = &StringMeta};
static struct objc_class Number = {.name = "NSNumber", .meta = &NumberMeta};

static int updates;
static Bool8 update(id o, SEL s) { (void)o; (void)s; ++updates; return 1; }
static void updateFloating(id o, SEL s) { (void)o; (void)s; ++updates; }
static const Rect kScreen = {0, 0, 390, 844};
static void layout(id o, SEL s) { if (o->ivars[0]) setFrame(o->ivars[0], s, o->bounds); }
static struct objc_class Variant = {.name = "Variant", .ivars = {"_sceneView"}};
static struct objc_class Lock = {.name = "PBUIPosterLockViewController", .super = &Variant,
    .methods = {M("updatePresentation", update), M("_updateFloatingLayer", updateFloating)}, .ivars = {0, "_realFloatingView"}};
static struct objc_class Home = {.name = "PBUIPosterHomeViewController", .super = &Variant,
    .methods = {M("updatePresentation", update)}};
static struct objc_class Still = {.name = "PBUISnapshotReplicaView", .super = &View,
    .methods = {M("layoutSubviews", layout)}, .ivars = {"_imageView"}};
static Class classes[] = {&View, &Effect, &String, &Number, &Lock, &Home, &Still};

Class objc_getClass(const char* n) {
  for (size_t i = 0; i < sizeof classes / sizeof *classes; ++i)
    if (strcmp(classes[i]->name, n) == 0) return classes[i];
  return 0;
}
Class object_getClass(id o) {  // a class's own is its metaclass
  for (size_t i = 0; i < sizeof classes / sizeof *classes; ++i)
    if ((id)classes[i] == o) return classes[i]->meta;
  return o->isa;
}
SEL sel_registerName(const char* n) { return (SEL)n; }
Method class_getInstanceMethod(Class c, SEL s) {
  for (; c; c = c->super)
    for (int i = 0; i < 12 && c->methods[i].name; ++i)
      if (strcmp(c->methods[i].name, (const char*)s) == 0) return &c->methods[i];
  return 0;
}
_Bool class_respondsToSelector(Class c, SEL s) { return class_getInstanceMethod(c, s) != 0; }
IMP class_getMethodImplementation(Class c, SEL s) { return class_getInstanceMethod(c, s)->imp; }
IMP method_setImplementation(Method m, IMP i) { IMP was = m->imp; m->imp = i; return was; }
Ivar class_getInstanceVariable(Class c, const char* n) {
  static struct objc_ivar slots[3] = {{0}, {1}, {2}};
  for (; c; c = c->super)
    for (int i = 0; i < 3; ++i)
      if (c->ivars[i] && strcmp(c->ivars[i], n) == 0) return &slots[i];
  return 0;
}
id object_getIvar(id o, Ivar i) { return o->ivars[i->slot]; }
id objc_getAssociatedObject(id o, const void* k) { (void)k; return o->associated; }
void objc_setAssociatedObject(id o, const void* k, id v, unsigned long p) { (void)k; (void)p; o->associated = v; }

static int failures;
static void expect(const char* what, int ok) {
  if (ok) return;
  ++failures;
  printf("FAIL %s\n", what);
}
static id view_in(id parent) {
  id v = new(&View);
  v->superview = parent;
  v->bounds = kScreen;
  return v;
}
static int moves(id v) {
  return v->transform.a == kZoom && v->transform.d == kZoom && v->effects == 2 && v->least[0] == kReach &&
         v->most[0] == -kReach && v->least[1] == kReach && v->most[1] == -kReach && v->bounds.w == kScreen.w;
}
static Bool8 presents(id o) { return ((Bool8 (*)(id, SEL))method(o, "updatePresentation"))(o, 0); }

int main(void) {
  // A SpringBoard without one of the classes' parts is left as it is.
  Still.ivars[0] = "_other";
  install();
  expect("nothing replaced where something is missing", class_getInstanceMethod(&Lock, (SEL) "updatePresentation")->imp == (IMP)update);
  Still.ivars[0] = "_imageView";
  install();

  id container = view_in(0), lock = new(&Lock);
  lock->ivars[0] = view_in(container);
  lock->ivars[1] = view_in(container);
  id subject = view_in(lock->ivars[1]);
  expect("the answer is kept", presents(lock) == 1 && updates == 1);
  expect("the lock screen's scene moves", moves(lock->ivars[0]));
  lock->ivars[1]->subviews[0] = subject;
  lock->ivars[1]->count = 1;
  ((void (*)(id, SEL))method(lock, "_updateFloatingLayer"))(lock, 0);
  expect("the subject moves", moves(subject) && updates == 2);
  presents(lock);
  expect("once", moves(lock->ivars[0]) && moves(subject));
  setFrame(lock->ivars[0], 0, kScreen);
  expect("a frame set makes it smaller", lock->ivars[0]->bounds.w < kScreen.w);
  presents(lock);
  expect("and is put right", moves(lock->ivars[0]));

  id home = new(&Home);
  presents(home);  // it shows the lock screen's: no scene of its own
  home->ivars[0] = view_in(container);
  home->ivars[0]->transform.a = 0.5;
  presents(home);
  expect("another's transform is left", home->ivars[0]->transform.a == 0.5 && home->ivars[0]->effects == 0);
  home->ivars[0] = view_in(container);
  presents(home);
  expect("the Home Screen's scene moves", moves(home->ivars[0]));
  home->ivars[0] = view_in(0);
  presents(home);
  expect("not one in no view", home->ivars[0]->effects == 0);

  id still = new(&Still);
  still->bounds = kScreen;
  for (int i = 0; i < 3; ++i) ((void (*)(id, SEL))method(still, "layoutSubviews"))(still, 0);  // no image view
  if (failures) return 1;
  still->ivars[0] = view_in(still);
  for (int i = 0; i < 3; ++i) ((void (*)(id, SEL))method(still, "layoutSubviews"))(still, 0);
  expect("the still image moves", moves(still->ivars[0]));
  expect("no edge shows", kScreen.w * (kZoom - 1) / 2 >= kReach && 375 * (kZoom - 1) / 2 >= kReach);
  if (failures) return 1;
  printf("parallax16test passed\n");
  return 0;
}
