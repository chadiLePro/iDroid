// SPDX-License-Identifier: GPL-3.0-or-later

// What AirDrop.m uses of iOS, declared for scripts/build-airdrop16.sh, which has no Apple SDK.
#pragma once
#import <Foundation/Foundation.h>
@interface UTType : NSObject
+ (UTType*)typeWithIdentifier:(NSString*)s;
- (BOOL)conformsToType:(UTType*)t;
@end
