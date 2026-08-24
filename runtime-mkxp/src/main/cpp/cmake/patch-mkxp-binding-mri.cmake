if(NOT DEFINED INPUT OR NOT DEFINED OUTPUT)
    message(FATAL_ERROR "patch-mkxp-binding-mri.cmake requires INPUT and OUTPUT")
endif()
if(NOT EXISTS "${INPUT}")
    message(FATAL_ERROR "pinned mkxp-z MRI binding source is missing: ${INPUT}")
endif()

file(READ "${INPUT}" content)
set(old_text [=[        rb_ary_store(script, 3, rb_utf8_str_new_cstr(decodeBuffer.c_str()));]=])
set(new_text [=[        std::string scriptSource(decodeBuffer.c_str(), bufferLen);
        const char *androidEncoding = SDL_getenv("ANDROID_PORT_RGSS_ENCODING");
        if (androidEncoding && androidEncoding[0]) {
            try {
                scriptSource = Encoding::convertString(scriptSource, androidEncoding);
            } catch (const Exception &e) {
                showMsg(std::string("Failed to convert RGSS script encoding: ") + e.msg);
                return;
            }
        }
        rb_ary_store(script, 3, rb_utf8_str_new(scriptSource.c_str(), scriptSource.size()));]=])
string(FIND "${content}" "${old_text}" old_offset)
if(old_offset EQUAL -1)
    message(FATAL_ERROR "pinned mkxp-z MRI script-decoding pattern changed; refusing unreviewed patch")
endif()
string(REPLACE "${old_text}" "${new_text}" content "${content}")
get_filename_component(output_directory "${OUTPUT}" DIRECTORY)
file(MAKE_DIRECTORY "${output_directory}")
file(WRITE "${OUTPUT}" "${content}")
