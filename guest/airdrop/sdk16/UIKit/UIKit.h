// SPDX-License-Identifier: GPL-3.0-or-later

// What AirDrop.m uses of iOS, declared for scripts/build-airdrop16.sh, which has no Apple SDK.
#pragma once
#import <Foundation/Foundation.h>
#define CGRectZero ((CGRect){{0, 0}, {0, 0}})
static inline CGRect CGRectMake(CGFloat x, CGFloat y, CGFloat w, CGFloat h) { return (CGRect){{x, y}, {w, h}}; }
static inline CGFloat CGRectGetMaxY(CGRect r) { return r.origin.y + r.size.height; }
enum {
  UIViewAutoresizingFlexibleLeftMargin = 1, UIViewAutoresizingFlexibleWidth = 2, UIViewAutoresizingFlexibleRightMargin = 4,
  UIViewAutoresizingFlexibleTopMargin = 8, UIViewAutoresizingFlexibleHeight = 16, UIViewAutoresizingFlexibleBottomMargin = 32,
};
#define NSTextAlignmentCenter 1  // UIKit's on iOS
#define UIActivityIndicatorViewStyleLarge 101
@interface UIImage : NSObject
@end
@interface UIColor : NSObject
@property(class, readonly) UIColor *systemBackgroundColor, *secondaryLabelColor;
@end
@interface UIView : NSObject
- (instancetype)initWithFrame:(CGRect)f;
@property(nonatomic) CGRect frame, bounds;
@property(nonatomic) NSUInteger autoresizingMask;
@property(nonatomic, copy) UIColor* backgroundColor;
@property(nonatomic, readonly) id window;
- (void)addSubview:(UIView*)v;
@end
@interface UILabel : UIView
@property(nonatomic, copy) NSString* text;
@property(nonatomic) NSInteger numberOfLines, textAlignment;
@property(nonatomic, strong) UIColor* textColor;
@end
@interface UIActivityIndicatorView : UIView
- (instancetype)initWithActivityIndicatorStyle:(NSInteger)s;
- (void)startAnimating;
@end
@interface UIViewController : NSObject
- (instancetype)initWithNibName:(NSString*)n bundle:(id)b;
@property(nonatomic, strong) UIView* view;
- (void)viewDidAppear:(BOOL)animated;
@end
@interface UINavigationController : UIViewController
@property(nonatomic, readonly) UIView* navigationBar;
@end
