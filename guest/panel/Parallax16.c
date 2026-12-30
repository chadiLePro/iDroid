// SPDX-License-Identifier: GPL-3.0-or-later

// iOS 16's wallpaper follows the phone's tilt again, as it did through iOS 15. Its SpringBoard
// still has the code, but every poster is told that parallax is disallowed and none draws the
// margin it needs. Here the views that show the wallpaper are drawn a little larger instead, and
// UIKit's own motion effects move them: the poster's live scene, the subject drawn over the
// clock, and the still image that stands in for them. A portal shows its source with what is done
// inside it, so those need nothing. UIKit leaves the effects out with Reduce Motion and in Low
// Power Mode, as it does for the icons.
//
// Loaded into SpringBoard by ikernel (proc.cpp) on iOS 16 only. Built by
// scripts/build-parallax16.sh without Apple's SDK, hence the declarations; what is not where it is
// expected is left alone. Tested on the host (tests/host/parallax16test.c).
typedef signed char Bool8;
typedef struct objc_class* Class;
typedef struct objc_object* id;
typedef struct objc_selector* SEL;
typedef struct objc_method* Method;
typedef struct objc_ivar* Ivar;
typedef void (*IMP)(void);
typedef struct { double a, b, c, d, tx, ty; } Affine;
typedef struct { double x, y, w, h; } Rect;

extern Class objc_getClass(const char*);
extern Class object_getClass(id);
extern SEL sel_registerName(const char*);
extern _Bool class_respondsToSelector(Class, SEL);
extern IMP class_getMethodImplementation(Class, SEL);
extern Method class_getInstanceMethod(Class, SEL);
extern IMP method_setImplementation(Method, IMP);
extern Ivar class_getInstanceVariable(Class, const char*);
extern id object_getIvar(id, Ivar);
extern id objc_getAssociatedObject(id, const void*);
extern void objc_setAssociatedObject(id, const void*, id, unsigned long);

// How far the wallpaper goes each way, in points, and how much larger it is drawn: 5% on each side
// is 18.75 points on the narrowest iPhone (375), so that no edge comes into view.
#define kReach 18.0
#define kZoom 1.1

static IMP method(id object, const char* name) {
  if (!object) return 0;
  SEL sel = sel_registerName(name);
  Class of = object_getClass(object);
  return class_respondsToSelector(of, sel) ? class_getMethodImplementation(of, sel) : 0;
}
#define CALL(type, object, name, ...) \
  ((type)method((id)(object), name))((id)(object), sel_registerName(name), ##__VA_ARGS__)

static id member(id object, const char* name) {
  Ivar ivar = object ? class_getInstanceVariable(object_getClass(object), name) : 0;
  return ivar ? object_getIvar(object, ivar) : 0;
}

static int is_view(id view) {
  return method(view, "addMotionEffect:") && method(view, "transform") && method(view, "setTransform:") &&
         method(view, "bounds") && method(view, "setFrame:") && method(view, "superview");
}

// The wallpaper goes the other way than the icons do, which puts it behind them.
static void add_effect(id view, const char* path, long axis) {
  id type = (id)objc_getClass("UIInterpolatingMotionEffect");
  id string = (id)objc_getClass("NSString"), number = (id)objc_getClass("NSNumber");
  if (!method(type, "alloc") || !method(string, "stringWithUTF8String:") || !method(number, "numberWithDouble:")) return;
  id effect = CALL(id (*)(id, SEL), type, "alloc");
  if (!method(effect, "initWithKeyPath:type:")) return;
  id key = CALL(id (*)(id, SEL, const char*), string, "stringWithUTF8String:", path);
  effect = CALL(id (*)(id, SEL, id, long), effect, "initWithKeyPath:type:", key, axis);
  if (!effect) return;
  id least = CALL(id (*)(id, SEL, double), number, "numberWithDouble:", kReach);
  id most = CALL(id (*)(id, SEL, double), number, "numberWithDouble:", -kReach);
  CALL(void (*)(id, SEL, id), effect, "setMinimumRelativeValue:", least);
  CALL(void (*)(id, SEL, id), effect, "setMaximumRelativeValue:", most);
  CALL(void (*)(id, SEL, id), view, "addMotionEffect:", effect);
  CALL(void (*)(id, SEL), effect, "release");
}

static void set_zoom(id view, double zoom) {
  Affine t = {zoom, 0, 0, zoom, 0, 0};
  CALL(void (*)(id, SEL, Affine), view, "setTransform:", t);
}

static double zoom_of(id view) {
  Affine t = CALL(Affine (*)(id, SEL), view, "transform");
  return t.b == 0 && t.c == 0 && t.a == t.d && t.tx == 0 && t.ty == 0 ? t.a : 0;
}

static int same_size(Rect a, Rect b) {
  double w = a.w - b.w, h = a.h - b.h;
  return w < 0.5 && w > -0.5 && h < 0.5 && h > -0.5;
}

static void follow_tilt(id view) {
  static const char kFollows;
  if (objc_getAssociatedObject(view, &kFollows)) return;
  objc_setAssociatedObject(view, &kFollows, view, 0);  // not retained: only that there is one
  add_effect(view, "center.x", 0);
  add_effect(view, "center.y", 1);
}

// `view`, which fills its superview. A frame set while it is drawn larger makes it smaller.
static void move_wallpaper(id view) {
  if (!is_view(view)) return;
  id superview = CALL(id (*)(id, SEL), view, "superview");
  if (!superview || !method(superview, "bounds")) return;
  const double zoom = zoom_of(view);
  if (zoom != 1 && zoom != kZoom) return;  // someone else's
  if (zoom == kZoom) {
    Rect all = CALL(Rect (*)(id, SEL), superview, "bounds");
    Rect own = CALL(Rect (*)(id, SEL), view, "bounds");
    if (!same_size(own, all)) {
      set_zoom(view, 1);
      CALL(void (*)(id, SEL, Rect), view, "setFrame:", all);
      set_zoom(view, kZoom);
    }
  } else {
    set_zoom(view, kZoom);
  }
  follow_tilt(view);
}

static void move_floating_layer(id controller) {
  id floating = member(controller, "_realFloatingView");
  if (!method(floating, "subviews")) return;
  id views = CALL(id (*)(id, SEL), floating, "subviews");
  if (!method(views, "count") || !method(views, "objectAtIndex:")) return;
  const unsigned long n = CALL(unsigned long (*)(id, SEL), views, "count");
  for (unsigned long i = 0; i < n; ++i) {
    id view = CALL(id (*)(id, SEL, unsigned long), views, "objectAtIndex:", i);
    move_wallpaper(view);
  }
}

static Bool8 (*lock_update)(id, SEL);
static Bool8 lock_updated(id self, SEL sel) {
  Bool8 r = lock_update(self, sel);
  move_wallpaper(member(self, "_sceneView"));
  move_floating_layer(self);
  return r;
}

static Bool8 (*home_update)(id, SEL);
static Bool8 home_updated(id self, SEL sel) {
  Bool8 r = home_update(self, sel);
  move_wallpaper(member(self, "_sceneView"));
  return r;
}

static void (*floating_update)(id, SEL);
static void floating_updated(id self, SEL sel) {
  floating_update(self, sel);
  move_floating_layer(self);
}

// It gives its image view a frame at each layout: at its own size, as above.
static void (*still_layout)(id, SEL);
static void still_laid_out(id self, SEL sel) {
  id image = member(self, "_imageView");
  if (!is_view(image)) {
    still_layout(self, sel);
    return;
  }
  const double zoom = zoom_of(image);
  if (zoom == kZoom) set_zoom(image, 1);
  still_layout(self, sel);
  if (zoom != 1 && zoom != kZoom) return;
  set_zoom(image, kZoom);
  follow_tilt(image);
}

static IMP replace(const char* class_name, const char* name, IMP with) {
  Class of = objc_getClass(class_name);
  Method m = of ? class_getInstanceMethod(of, sel_registerName(name)) : 0;
  return m ? method_setImplementation(m, with) : 0;
}

static int has(const char* class_name, const char* name, const char* ivar) {
  Class of = objc_getClass(class_name);
  return of && class_getInstanceMethod(of, sel_registerName(name)) && class_getInstanceVariable(of, ivar);
}

__attribute__((constructor)) static void install(void) {
  // All or none: a still image that does not move with the live wallpaper would make it jump.
  if (!has("PBUIPosterLockViewController", "updatePresentation", "_sceneView") ||
      !has("PBUIPosterLockViewController", "_updateFloatingLayer", "_realFloatingView") ||
      !has("PBUIPosterHomeViewController", "updatePresentation", "_sceneView") ||
      !has("PBUISnapshotReplicaView", "layoutSubviews", "_imageView"))
    return;
  lock_update = (Bool8 (*)(id, SEL))replace("PBUIPosterLockViewController", "updatePresentation", (IMP)lock_updated);
  floating_update =
      (void (*)(id, SEL))replace("PBUIPosterLockViewController", "_updateFloatingLayer", (IMP)floating_updated);
  home_update = (Bool8 (*)(id, SEL))replace("PBUIPosterHomeViewController", "updatePresentation", (IMP)home_updated);
  still_layout = (void (*)(id, SEL))replace("PBUISnapshotReplicaView", "layoutSubviews", (IMP)still_laid_out);
}
