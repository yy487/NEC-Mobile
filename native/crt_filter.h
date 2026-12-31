#pragma once
#include <cstdint>
#include <cstddef>

// Both hosts use opaque 32-bit pixels with green in the middle byte. The
// two outer channels receive identical treatment for RGBA and BGRA buffers.
namespace crt {
enum Mode { Off, Soft, Classic };
inline int mode(int value) { return value==Soft || value==Classic ? value : Off; }

namespace detail {
// A lookup supplies the bright beam and the gap below it in one operation.
// Compensate the midtones without lifting black or clipping white text.
struct Beam {
    uint64_t lit[256], mask[256];
    explicit Beam(bool classic) {
        for(int c=0;c<256;++c) {
            int peak=c+(c*(255-c)*(classic?32:13)+12750)/25500;
            int gap=(c*(classic?72:87)+c*c*(classic?9:5)/255+50)/100;
            lit[c]=uint64_t(peak) | (uint64_t(gap)<<32);
            mask[c]=classic ? uint64_t((peak*95+50)/100) | (uint64_t((gap*95+50)/100)<<32) : lit[c];
        }
    }
    uint64_t pixel(uint32_t p,bool green) const {
        const auto* outer=green ? mask : lit;
        const auto* middle=green ? lit : mask;
        return 0xff000000ff000000ULL | outer[p&255] | (middle[(p>>8)&255]<<8) | (outer[(p>>16)&255]<<16);
    }
};

// Each half of the beam picks up a little light from the adjacent dot.
template<int shift>
inline uint32_t spread(uint32_t p,uint32_t neighbor) {
    constexpr uint32_t weight=(1u<<shift)-1, half=1u<<(shift-1);
    constexpr uint32_t rb=0xff00ffu, g=0xff00u;
    return ((((p&rb)*weight+(neighbor&rb)+half*0x10001u)>>shift)&rb) |
           ((((p&g)*weight+(neighbor&g)+half*0x100u)>>shift)&g);
}

template<int shift>
inline void draw(const uint32_t* src,unsigned w,unsigned h,uint32_t* dst,unsigned stride) {
    static const Beam beam(shift==3);
    for(unsigned y=0;y<h;++y) {
        const auto* row=src+size_t(y)*w;
        auto* top=dst+size_t(y)*2*stride;
        auto* gap=top+stride;
        uint32_t previous=row[0];
        for(unsigned x=0;x<w;++x) {
            uint32_t c=row[x], next=x+1<w ? row[x+1] : c;
            uint64_t left=beam.pixel(spread<shift>(c,previous),false);
            uint64_t right=beam.pixel(spread<shift>(c,next),true);
            top[x*2]=uint32_t(left); top[x*2+1]=uint32_t(right);
            gap[x*2]=uint32_t(left>>32); gap[x*2+1]=uint32_t(right>>32);
            previous=c;
        }
    }
}
}

// Output is exactly 2w x 2h. Stride is in pixels, including surface padding.
// The source remains available to screenshots, state thumbnails and input.
inline void render(const uint32_t* src,unsigned w,unsigned h,uint32_t* dst,unsigned stride,int filter) {
    if(!src || !dst || !w || !h || w>2048 || h>2048 || stride<w*2) return;
    if(filter==Classic) detail::draw<3>(src,w,h,dst,stride);
    else if(filter==Soft) detail::draw<4>(src,w,h,dst,stride);
}
}
