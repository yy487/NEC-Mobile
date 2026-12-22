#import <Foundation/Foundation.h>
#include "media.h"
#include <algorithm>
#include <array>
#include <cstring>
#include <fcntl.h>
#include <memory>
#include <stdexcept>
#include <vector>
#include <zlib.h>

// NECZ v1 stores only the indices of shared template blocks. The v2 asset
// must stay available even when another template becomes the default.
const unsigned char* freeDosBlock(unsigned index) {
    using Block = std::array<unsigned char, mediaBlock>;
    static const auto blocks = [] {
        std::vector<std::unique_ptr<Block>> result;
        @autoreleasepool {
            NSString *path = [NSBundle.mainBundle.bundlePath stringByAppendingPathComponent:@"AppResources/dos/boot/freedos-v2.hdi.gz"];
            std::unique_ptr<gzFile_s, decltype(&gzclose)> input(gzopen(path.fileSystemRepresentation, "rb"), gzclose);
            if (!input) throw std::runtime_error("FreeDOS v2 template missing");
            for (size_t left = 32034816; left;) {
                auto block = std::make_unique<Block>();
                auto count = std::min(left,mediaBlock);
                if (gzread(input.get(),block->data(),unsigned(count)) != int(count))
                    throw std::runtime_error("FreeDOS v2 template incomplete");
                if (!block->front() && !memcmp(block->data(),block->data()+1,mediaBlock-1)) block.reset();
                result.push_back(std::move(block));
                left -= count;
            }
        }
        return result;
    }();
    return index < blocks.size() && blocks[index] ? blocks[index]->data() : nullptr;
}

FILE* mediaStream(const char* path) {
    auto media = mediaOpen(path, O_RDONLY);
    if (!media) return nullptr;
    auto stream = funopen(media,
        [](void* p,char* b,int n) { return int(mediaRead(static_cast<Media*>(p),b,n)); }, nullptr,
        [](void* p,fpos_t offset,int origin) { return fpos_t(mediaSeek(static_cast<Media*>(p),offset,origin)); },
        [](void* p) { return mediaClose(static_cast<Media*>(p)); });
    if (!stream) mediaClose(media);
    return stream;
}
