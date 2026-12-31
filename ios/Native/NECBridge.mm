#import "NECBridge.h"
#include "host_engine.h"
#include "dos_disk.h"
#include "media.h"
#include "pc98/cd_image.h"
#include <fcntl.h>
#include <unistd.h>
#include <memory>
#include <optional>

static NSString *text(const std::string& value) { return [[NSString alloc] initWithBytes:value.data() length:value.size() encoding:NSUTF8StringEncoding] ?: @"内核返回了非 UTF-8 消息"; }
static std::string bytes(NSData *data) { return data.length ? std::string(static_cast<const char *>(data.bytes), data.length) : std::string(); }
static std::vector<NecDos::File> diskFiles(NSArray<NSDictionary *> *files) {
    std::vector<NecDos::File> result;
    for (NSDictionary *file in files) result.push_back({[file[@"host"] UTF8String], bytes(file[@"name"])});
    return result;
}
@implementation NECBridge
+ (NSString *)start:(NSInteger)platform directory:(NSString *)directory first:(NSString *)first second:(NSString *)second mode:(NSInteger)mode firstIndex:(NSInteger)firstIndex secondIndex:(NSInteger)secondIndex {
    try { return NecEngine::start(int(platform),directory.UTF8String,first.UTF8String,second.UTF8String,int(mode),int(firstIndex),int(secondIndex),true) ? @"" : @"已有运行中的内核"; }
    catch (const std::exception& error) { return text(error.what()); }
}
+ (void)stop { NecEngine::stop(); }
+ (void)pause:(BOOL)value { NecEngine::pause(value); }
+ (void)key:(NSInteger)code down:(BOOL)down { NecEngine::key(int(code),down); }
+ (void)mouseX:(NSInteger)x y:(NSInteger)y buttons:(NSInteger)buttons { NecEngine::mouse(int(x),int(y),int(buttons)); }
+ (void)releaseKeys { NecEngine::releaseKeys(); }
+ (void)reset { NecEngine::reset(); }
+ (void)flush { NecEngine::flush(); }
+ (void)audioChanged { NecEngine::audioChanged(); }
+ (void)speed:(NSInteger)percent { NecEngine::speed((int)percent); }
+ (NSInteger)startupState { return NecEngine::startup(); }
+ (NSUInteger)videoGeometry { return NecEngine::geometry(); }
+ (NSString *)statusText { return text(NecEngine::statusText()); }
+ (NSString *)startupError { return text(NecEngine::errorText()); }
+ (NSString *)machineInfo { return text(NecEngine::machineText()); }
+ (NSString *)audioInfo { return text(NecEngine::audioText()); }
+ (NSString *)takeWarning { return text(NecEngine::takeWarning()); }
+ (BOOL)mouseActive { return NecEngine::mouseActive(); }
+ (NSString *)disk:(NSInteger)drive { return text(NecEngine::disk(int(drive))); }
+ (NSInteger)diskIndex:(NSInteger)drive { return NecEngine::diskIndex(int(drive)); }
+ (NSString *)mount:(NSInteger)drive path:(NSString *)path index:(NSInteger)index { return text(NecEngine::mount(int(drive),path.UTF8String,int(index))); }
+ (NSString *)state:(NSString *)folder load:(BOOL)load { return text(NecEngine::state(folder.UTF8String,load)); }
+ (NSString *)checkpoint:(NSString *)folder { return text(NecEngine::checkpoint(folder.UTF8String)); }
+ (NSString *)memory:(NSInteger)action numbers:(NSArray<NSNumber *> *)numbers {
    std::vector<int64_t> args;
    for (NSNumber *number in numbers) args.push_back(number.longLongValue);
    return text(NecEngine::memory(int(action),std::move(args)));
}
+ (void)cancelSearch:(BOOL)cancel { NecEngine::cancelSearch(cancel); }
+ (NSData *)dosTrace { auto data = NecEngine::dosTrace(); return [NSData dataWithBytes:data.data() length:data.size()]; }
+ (NSData *)debugSnapshot:(NSInteger)action address:(uint32_t)address bank:(NSInteger)bank {
    auto data=NecEngine::debug(int(action),address,int(bank));
    return [NSData dataWithBytes:data.data() length:data.size()];
}
+ (NSInteger)cdTracks:(NSString *)cue {
    try { CdImage image; return image.open(cue.fileSystemRepresentation); }
    catch (...) { return -3; }
}
+ (BOOL)sessionActive { return NecEngine::running(); }
+ (int64_t)mediaLength:(NSString *)path {
    auto f = mediaOpen(path.fileSystemRepresentation,O_RDONLY);
    if (!f) return -1;
    auto length = mediaSize(f);
    mediaClose(f);
    return length;
}
+ (NSData *)mediaHeader:(NSString *)path offset:(int64_t)offset length:(NSInteger)length {
    if (length < 0 || length > 65536) return nil;
    std::unique_ptr<Media, decltype(&mediaClose)> f(mediaOpen(path.fileSystemRepresentation,O_RDONLY),mediaClose);
    if (!f || mediaSeek(f.get(),offset,SEEK_SET) != offset) return nil;
    NSMutableData *data = [NSMutableData dataWithLength:length];
    auto actual = mediaRead(f.get(),data.mutableBytes,length);
    if (actual < 0) return nil;
    data.length = NSUInteger(actual);
    return data;
}
+ (NSString *)copyMedia:(NSString *)source target:(NSString *)target level:(NSInteger)level shared:(BOOL)shared {
    std::unique_ptr<Media, decltype(&mediaClose)> input(mediaOpen(source.fileSystemRepresentation,O_RDONLY),mediaClose);
    if (!input) return @"无法打开磁盘或压缩索引已损坏";
    const auto size = mediaSize(input.get());
    if (size <= 0 || size > mediaLimit) return @"磁盘为空或超过 4 GiB";
    int fd = open(target.fileSystemRepresentation,O_CREAT|O_EXCL|O_WRONLY|O_CLOEXEC,0600);
    if (fd < 0) return @"无法创建暂存磁盘";
    bool ok = false;
    try {
        ok = packMedia([&](void* b,int n) { return int(mediaRead(input.get(),b,n)); },
                       fd, size, int(level), shared) == size;
    } catch (...) {}
    if (close(fd)) ok = false;
    if (!ok) { unlink(target.fileSystemRepresentation); return @"磁盘转换失败，请检查镜像和剩余空间"; }
    return @"";
}
+ (BOOL)validSoundFont:(NSString *)path { return NecEngine::validSoundFont(path.UTF8String); }
+ (NSString *)inspectDisk:(NSString *)path { return text(NecDos::inspect(path.UTF8String)); }
+ (NSString *)extractDisk:(NSString *)path target:(NSString *)target {
    try { return text(NecDos::extract(path.fileSystemRepresentation,target.fileSystemRepresentation)); }
    catch (const std::exception& error) { return text(error.what()); }
}
+ (NSString *)installedDisk:(NSString *)path target:(NSString *)target startup:(NSData *)startup {
    try { NecDos::installed(path.fileSystemRepresentation,target.fileSystemRepresentation,bytes(startup)); return @""; }
    catch (const std::exception& error) { return text(error.what()); }
}
+ (NSString *)rebuildDisk:(NSString *)path target:(NSString *)target files:(NSArray<NSDictionary *> *)files startup:(NSData *)startup autoexec:(NSData *)autoexec rootLayout:(BOOL)rootLayout auxiliary:(BOOL)auxiliary {
    try { NecDos::build(path.fileSystemRepresentation,target.fileSystemRepresentation,diskFiles(files),bytes(startup),bytes(autoexec),rootLayout,auxiliary); return @""; }
    catch (const std::exception& error) { return text(error.what()); }
}
+ (NSData *)dosAutoexec:(NSString *)path {
    try { auto result=NecDos::autoexec(path.UTF8String); return [NSData dataWithBytes:result.data() length:result.size()]; }
    catch (...) { return [NSData data]; }
}
+ (NSString *)buildDos:(NSString *)source target:(NSString *)target files:(NSArray<NSDictionary *> *)files startup:(NSData *)startup autoexec:(NSData *)autoexec {
    try { NecDos::build(source.UTF8String,target.UTF8String,diskFiles(files),bytes(startup),bytes(autoexec)); return @""; }
    catch (const std::exception& error) { return text(error.what()); }
}
+ (NSString *)prepareFloppy:(NSString *)source target:(NSString *)target files:(NSArray<NSDictionary *> *)files autoexec:(NSData *)autoexec config:(NSData *)config label:(NSData *)label {
    try { NecDos::floppy(source.UTF8String,target.UTF8String,autoexec ? std::optional<std::string>(bytes(autoexec)) : std::nullopt,
            config ? std::optional<std::string>(bytes(config)) : std::nullopt,diskFiles(files), label ? std::optional<std::string>(bytes(label)) : std::nullopt); return @""; }
    catch (const std::exception& error) { return text(error.what()); }
}
@end
