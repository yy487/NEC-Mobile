#pragma once
#include "cd_bridge.h"
#include "../media.h"
#include <algorithm>
#include <array>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <memory>
#include <sstream>
#include <string>
#include <vector>

// The importers resolve user/ZIP names and store ASCII sheets next to numbered
// private BINs. Never resolve an arbitrary FILE path supplied by a sheet or save.
class CdImage {
    using File = std::unique_ptr<Media, decltype(&mediaClose)>;
    struct Source {
        Media* file = nullptr;
        int64_t offset = 0;
        int index0 = -1, index1 = -1, gap = 0, skip = 0;
        int begin() const { return index0 < 0 ? index1 : index0; }
    };
    std::vector<File> files;
    std::array<Source,99> source{};
    NecCdV1 disc{};
    unsigned dataReads = 0, rawReads = 0, audioReads = 0, failures = 0, lastLba = 0, lastError = 0, lastTrack = 0;

    static int number(const std::string& s) {
        if (s.empty() || s.size() > 3 || s.find_first_not_of("0123456789") != std::string::npos) return -1;
        int n = 0;
        for (char c : s) n = n*10 + c-'0';
        return n;
    }
    static int frames(const std::string& s) {
        const auto a = s.find(':'), b = s.rfind(':');
        if (a == b) return -1;
        int m = number(s.substr(0,a)), sec = number(s.substr(a+1,b-a-1)), f = number(s.substr(b+1));
        return m<0 || sec<0 || sec>=60 || f<0 || f>=75 ? -1 : (m*60+sec)*75+f;
    }
    // INDEX times restart at every FILE. INDEX 00 consumes bytes, PREGAP
    // consumes only disc time. A mixed-mode BIN is not a fixed-stride array.
    bool layout() {
        int64_t offset = 0;
        uint32_t lba = 0;
        for (unsigned i=0; i<disc.tracks; ++i) {
            auto& s = source[i];
            auto& t = disc.toc[i];
            if (s.index1 < 0 || s.begin() > s.index1) return false;
            if (!i || source[i-1].file != s.file) {
                if (i && s.begin() != 0) return false;
                offset = int64_t(s.begin()) * t.sectorSize;
            }
            int64_t remaining = mediaSize(s.file) - offset;
            if (remaining <= 0) return false;
            int64_t count;
            if (i+1 < disc.tracks && source[i+1].file == s.file) {
                count = source[i+1].begin() - s.begin();
            } else {
                if (remaining % t.sectorSize) return false;
                count = remaining / t.sectorSize;
            }
            int storedGap = s.index1 - s.begin();
            if (count <= storedGap || count*t.sectorSize > remaining) return false;
            s.offset = offset;
            offset += count*t.sectorSize;
            if (!i) {  // the first data sector is LBA zero
                s.offset += int64_t(storedGap)*t.sectorSize;
                count -= storedGap;
                s.gap = storedGap = 0;
            }
            t.start = lba;
            t.index = lba + s.gap + storedGap;
            if (int64_t(lba)+s.gap+count > 100*60*75) return false;
            lba += uint32_t(s.gap+count);
            t.end = lba;
        }
        return disc.tracks && !disc.toc[0].audio;
    }
    bool sector(uint32_t lba, void* dest, unsigned bytes, bool raw) {
        lastLba = lba;
        auto end = disc.toc + disc.tracks;
        auto t = std::upper_bound(disc.toc,end,lba,[](uint32_t p,const NecCdTrack& track){return p < track.end;});
        if (t == end || !dest || !bytes || bytes > (raw ? 2352u : 2048u)) return false;
        const auto& s = source[t-disc.toc];
        lastTrack = unsigned(t-disc.toc)+1;
        if ((raw && t->sectorSize != 2352) || (!raw && t->audio)) return false;
        int64_t at = int64_t(lba) - t->start - s.gap;
        if (at < 0) {
            std::memset(dest,0,bytes);
        } else {
            int64_t pos = s.offset + at*t->sectorSize + (raw ? 0 : s.skip);
            if (mediaSeek(s.file,pos,SEEK_SET) != pos || mediaRead(s.file,dest,bytes) != bytes) return false;
        }
        if (t->audio) ++audioReads; else if (raw) ++rawReads; else ++dataReads;
        return true;
    }
    static int read(void* image, uint32_t lba, void* dest, uint32_t bytes, int raw) noexcept {
        auto& cd = *static_cast<CdImage*>(image);
        try { if (cd.sector(lba,dest,bytes,raw != 0)) return 1; } catch (...) {}
        ++cd.failures;
        cd.lastError = lba;
        return 0;
    }
public:
    CdImage() = default;
    CdImage(const CdImage&) = delete;
    CdImage& operator=(const CdImage&) = delete;
    const NecCdV1* bridge() const { return &disc; }
    // Positive = track count. Distinguish missing files, unsupported formats
    // and bad timing/lengths so the user can fix the selection at import time.
    int open(const std::string& path) {
        auto slash = path.find_last_of("/\\");
        std::string folder = path.substr(0,slash+1), leaf = path.substr(slash+1);
        if (leaf.size()!=18 || leaf.substr(0,2)!="cd" || leaf.substr(14)!=".cue" ||
            leaf.substr(2,12).find_first_not_of("0123456789abcdef")!=std::string::npos) return -1;
        File sheet(mediaOpen(path.c_str(),O_RDONLY),mediaClose);
        if (!sheet) return -1;
        const auto length = mediaSize(sheet.get());
        if (length<=0 || length>65536) return -3;
        std::string text(size_t(length),'\0');
        if (mediaRead(sheet.get(),text.data(),text.size())!=length || text.find('\0')!=std::string::npos) return -3;
        std::istringstream lines(text);
        std::string line, keyword, a, b, extra;
        bool newFile = false;
        while (std::getline(lines,line)) {
            std::istringstream row(line);
            if (!(row >> keyword)) continue;
            if (!(row >> a)) return -3;
            if (keyword=="FILE") {
                if (newFile || files.size()>=99 || !(row>>b) || b!="BINARY" || row>>extra) return -2;
                std::string bin = leaf.substr(0,14)+"-"+std::to_string(files.size()+1)+".bin";
                if (a != "\""+bin+"\"") return -1;
                files.emplace_back(mediaOpen((folder+bin).c_str(),O_RDONLY),mediaClose);
                if (!files.back() || mediaSize(files.back().get())<=0) return -1;
                newFile = true;
            } else if (keyword=="TRACK") {
                if (files.empty() || disc.tracks>=99 || number(a)!=int(disc.tracks)+1 || !(row>>b) || row>>extra) return -3;
                Source& s = source[disc.tracks];
                NecCdTrack& t = disc.toc[disc.tracks++];
                s.file = files.back().get();
                newFile = false;
                if (b=="MODE1/2048") t.sectorSize = 2048;
                else if (b=="MODE1/2352") { t.sectorSize = 2352; s.skip = 16; }
                else if (b=="MODE2/2352") { t.sectorSize = 2352; s.skip = 24; }
                else if (b=="AUDIO") { t.sectorSize = 2352; t.audio = 1; }
                else return -2;
            } else {
                if (!disc.tracks || newFile) return -3;
                auto& s = source[disc.tracks-1];
                if (keyword=="PREGAP") {
                    if (s.gap || s.index1>=0 || (s.gap=frames(a))<0 || row>>extra) return -3;
                } else if (keyword=="INDEX") {
                    if (!(row>>b) || row>>extra || number(a)<0 || frames(b)<0) return -3;
                    if (number(a)==0 && s.index0<0 && s.index1<0) s.index0 = frames(b);
                    else if (number(a)==1 && s.index1<0) s.index1 = frames(b);
                    else if (number(a)<2 || s.index1<0) return -3;
                } else return -2;
            }
        }
        if (newFile || !layout()) return -3;
        disc.size = sizeof(disc);
        disc.read = read;
        disc.image = this;
        return int(disc.tracks);
    }
    std::string summary() const {
        std::ostringstream out;
        out << "IDE #3  CD-ROM  " << disc.tracks << " tracks  " << disc.toc[disc.tracks-1].end << " sectors\n"
            << "DATA " << dataReads << "  CD-DA " << audioReads << "  RAW " << rawReads
            << "\nRead errors " << failures;
        if (lastTrack) out << "  T" << lastTrack << " LBA " << lastLba;
        if (failures) out << "  failed LBA " << lastError;
        for (unsigned i=0; i<disc.tracks; ++i) {
            const auto& t = disc.toc[i];
            out << "\nT" << i+1 << (t.audio ? " AUDIO " : " DATA  ") << t.sectorSize << "  LBA " << t.index;
            if (t.index!=t.start) out << "  gap " << t.index-t.start;
        }
        return out.str();
    }
};
