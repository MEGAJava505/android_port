if(NOT DEFINED OUTPUT OR OUTPUT STREQUAL "")
    message(FATAL_ERROR "OUTPUT is required")
endif()
string(LENGTH "${REVISION}" REVISION_LENGTH)
if(
    NOT DEFINED REVISION
    OR NOT REVISION MATCHES "^[0-9a-f]+$"
    OR REVISION_LENGTH LESS 7
    OR REVISION_LENGTH GREATER 40
)
    message(FATAL_ERROR "REVISION must be a lowercase Git id")
endif()

file(WRITE "${OUTPUT}" "#define GITREV \"${REVISION}\"\n")
