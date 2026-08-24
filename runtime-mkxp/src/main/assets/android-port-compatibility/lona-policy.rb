# Android Port audited LonaRPG policy. Loaded before mkxp-z's CC0 win32_wrap.rb.
class Win32API
  const_set(:NATIVE_ON_WINDOWS, false) unless const_defined?(:NATIVE_ON_WINDOWS)
  const_set(:TOLERATE_ERRORS, false) unless const_defined?(:TOLERATE_ERRORS)
end

class Bitmap
  alias_method :android_port_native_initialize, :initialize unless method_defined?(:android_port_native_initialize)
end
