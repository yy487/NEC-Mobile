#import <UIKit/UIKit.h>
NS_ASSUME_NONNULL_BEGIN
@interface NECDisplayView : UIView
@property(nonatomic, copy) NSString *aspect;
@property(nonatomic) CGFloat magnification;
@property(nonatomic) CGPoint pan;
@property(nonatomic) NSInteger crtMode;
- (void)render;
- (nullable NSData *)snapshotPNG;
@end

@interface NECBridge : NSObject
+ (NSString *)start:(NSInteger)platform directory:(NSString *)directory first:(NSString *)first second:(NSString *)second mode:(NSInteger)mode firstIndex:(NSInteger)firstIndex secondIndex:(NSInteger)secondIndex;
+ (void)stop;
+ (void)pause:(BOOL)value;
+ (void)key:(NSInteger)code down:(BOOL)down;
+ (void)mouseX:(NSInteger)x y:(NSInteger)y buttons:(NSInteger)buttons;
+ (void)releaseKeys;
+ (void)reset;
+ (void)flush;
+ (void)audioChanged;
+ (void)speed:(NSInteger)percent;
+ (NSInteger)startupState;
+ (NSUInteger)videoGeometry;
+ (NSString *)statusText;
+ (NSString *)startupError;
+ (NSString *)machineInfo;
+ (NSString *)audioInfo;
+ (NSString *)takeWarning;
+ (BOOL)mouseActive;
+ (NSString *)disk:(NSInteger)drive;
+ (NSInteger)diskIndex:(NSInteger)drive;
+ (NSString *)mount:(NSInteger)drive path:(NSString *)path index:(NSInteger)index;
+ (NSString *)state:(NSString *)folder load:(BOOL)load;
+ (NSString *)checkpoint:(NSString *)folder;
+ (NSString *)memory:(NSInteger)action numbers:(NSArray<NSNumber *> *)numbers;
+ (void)cancelSearch:(BOOL)cancel;
+ (NSData *)dosTrace;
+ (NSData *)debugSnapshot:(NSInteger)action address:(uint32_t)address bank:(NSInteger)bank NS_SWIFT_NAME(debugSnapshot(_:address:bank:));
+ (NSInteger)cdTracks:(NSString *)cue NS_SWIFT_NAME(cdTracks(_:));
+ (BOOL)sessionActive;
+ (int64_t)mediaLength:(NSString *)path;
+ (nullable NSData *)mediaHeader:(NSString *)path offset:(int64_t)offset length:(NSInteger)length;
+ (NSString *)copyMedia:(NSString *)source target:(NSString *)target level:(NSInteger)level shared:(BOOL)shared;
+ (BOOL)validSoundFont:(NSString *)path;
+ (NSString *)inspectDisk:(NSString *)path;
+ (NSString *)extractDisk:(NSString *)path target:(NSString *)target;
+ (NSString *)installedDisk:(NSString *)path target:(NSString *)target startup:(NSData *)startup;
+ (NSString *)rebuildDisk:(NSString *)path target:(NSString *)target files:(NSArray<NSDictionary *> *)files startup:(NSData *)startup autoexec:(NSData *)autoexec rootLayout:(BOOL)rootLayout auxiliary:(BOOL)auxiliary;
+ (NSData *)dosAutoexec:(NSString *)path;
+ (NSString *)buildDos:(NSString *)source target:(NSString *)target files:(NSArray<NSDictionary *> *)files startup:(NSData *)startup autoexec:(NSData *)autoexec;
+ (NSString *)prepareFloppy:(NSString *)source target:(NSString *)target files:(NSArray<NSDictionary *> *)files autoexec:(nullable NSData *)autoexec config:(nullable NSData *)config label:(nullable NSData *)label;
@end
@interface NECBridge (Archive)
+ (NSString *)gzip:(NSString *)source target:(NSString *)target;
+ (NSString *)compactRaw:(NSString *)source target:(NSString *)target;
+ (NSString *)repack:(NSString *)source target:(NSString *)target;
+ (NSString *)gunzip:(NSString *)source target:(NSString *)target;
+ (NSString *)extractZip:(NSString *)source target:(NSString *)target;
+ (NSString *)extractBackup:(NSString *)source target:(NSString *)target;
@end
NS_ASSUME_NONNULL_END
