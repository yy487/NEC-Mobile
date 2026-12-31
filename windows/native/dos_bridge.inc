// Windows bindings for the same FatFs volume probe used on Android.
// FatFs is configured for one volume. One call owns the mount throughout.
extern "C" __declspec(dllexport) const char* nec_inspect_v1(const wchar_t* image) noexcept {
    static thread_local std::string data;
    try {
        std::lock_guard<std::mutex> hold(fatMutex);
        Volume volume(std::filesystem::path(image).u8string(),false,true);
        data=inspectVolume(volume);
    } catch(const std::exception& e) {
        data="{\"supported\":false,\"reason\":"+jsonText(e.what())+"}";
    } catch(...) { return nullptr; }
    return data.c_str();
}

// The caller supplies CP932 guest paths (one per line) and flat, generated
// payload names in a private staging folder. Never use guest names as host paths.
namespace {
std::string cleanGuest(const std::string& name) {
    require(name.size()>0 && name.size()<240 && name.front()!='/' &&
            name.find(':')==std::string::npos && name.find('\0')==std::string::npos,
            "Invalid guest path");
    std::string result="0:/";
    for(size_t at=0;at<name.size();) {
        size_t next=name.find('/',at);
        auto part=name.substr(at,next-at);
        require(part!="" && part!="." && part!="..","Invalid DOS path");
        for(size_t i=0;i<part.size();++i) {
            auto b=uint8_t(part[i]);
            if((b>=0x81 && b<=0x9f) || (b>=0xe0 && b<=0xfc))
                require(++i<part.size() && uint8_t(part[i])>=0x40,"Invalid CP932 path");
            else require(b>32 && b!='\\' && b!='*' && b!='?', "Invalid guest name");
        }
        result+=part;
        if(next==std::string::npos) break;
        result+='/';
        at=next+1;
    }
    return result;
}
}
extern "C" __declspec(dllexport) int nec_dos_extract_v1(const wchar_t* image,const wchar_t* dir) noexcept try {
    std::lock_guard<std::mutex> hold(fatMutex);
    std::filesystem::path base(dir);
    std::ifstream names(base/L"names.oem",std::ios::binary);
    if(!names) return 0;
    Volume volume(std::filesystem::path(image).u8string(),false,true);
    if(volume.disk.inferred) return 0;
    unsigned i=0;
    uint64_t total=0;
    std::string path;
    while(std::getline(names,path)) {
        if(++i>8224) return 0;
        FIL input{};
        if(f_open(&input,cleanGuest(path).c_str(),FA_READ)!=FR_OK) return 0;
        total+=f_size(&input);
        if(total>(256ull<<20)) { f_close(&input); return 0; }
        std::ofstream dest(base/std::to_string(i),std::ios::binary|std::ios::trunc);
        std::array<char,65536> chunk{};
        unsigned count=0;
        do {
            if(f_read(&input,chunk.data(),UINT(chunk.size()),&count)!=FR_OK) { f_close(&input); return 0; }
            dest.write(chunk.data(),count);
        } while(count==chunk.size() && dest);
        dest.close();
        if(f_close(&input)!=FR_OK || !dest) return 0;
    }
    return names.eof()?1:0;
} catch(...) { return 0; }

extern "C" __declspec(dllexport) int nec_dos_prepare_v1(const wchar_t* staging,const wchar_t* dir) noexcept try {
    std::lock_guard<std::mutex> hold(fatMutex);
    std::filesystem::path base(dir);
    std::ifstream names(base/L"names.oem",std::ios::binary);
    if(!names) return 0;
    Volume volume(std::filesystem::path(staging).u8string(),true,true);
    requireDosSystem();
    std::string name;
    unsigned i=0;
    while(std::getline(names,name)) {
        if(++i>8224) return 0;
        auto path=cleanGuest(name);
        for(size_t pos=path.find('/',3);pos!=std::string::npos;pos=path.find('/',pos+1)) {
            auto result=f_mkdir(path.substr(0,pos).c_str());
            if(result!=FR_OK && result!=FR_EXIST) return 0;
        }
        bool script=path=="0:/AUTOEXEC.BAT" || path=="0:/CONFIG.SYS" || path=="0:/NECMOB/START.BAT";
        if(script) f_chmod(path.c_str(),0,AM_RDO);
        std::ifstream source(base/std::to_string(i),std::ios::binary);
        if(!source) return 0;
        FIL file{};
        if(f_open(&file,path.c_str(),FA_WRITE|(script?FA_CREATE_ALWAYS:FA_CREATE_NEW))!=FR_OK) return 0;
        std::array<char,65536> data{};
        while(source) {
            source.read(data.data(),data.size());
            auto n=UINT(source.gcount());
            UINT written=0;
            if(f_write(&file,data.data(),n,&written)!=FR_OK || written!=n) { f_close(&file); return 0; }
        }
        if(f_close(&file)!=FR_OK || source.bad()) return 0;
    }
    return names.eof() && fflush(volume.disk.file)==0 && fsync(fileno(volume.disk.file))==0;
} catch(...) { return 0; }
