# Narrow, fail-closed Win32API compatibility surface for the fingerprinted LonaRPG build.
module AndroidPortWin32
  module Buffer
    def self.write(target, bytes)
      return 0 unless target.respond_to?(:replace)
      target.replace(bytes)
      1
    end
  end

  class ReturnZero
    def call(_args) = 0
  end

  class ReturnOne
    def call(_args) = 1
  end
end

module Win32API_Impl
  module User32
    class FindWindow
      def call(_args) = 42
    end
    class FindWindowEx < FindWindow; end
    class CreateWindowEx
      def call(_args) = 43
    end
    class GetWindowRect
      def call(args)
        AndroidPortWin32::Buffer.write(args[1], [0, 0, Graphics.width, Graphics.height].pack('l4'))
      end
    end
    class GetSystemMetrics
      def call(args)
        case args[0]
        when 0 then Graphics.width
        when 1 then Graphics.height
        else 0
        end
      end
    end
    class SystemParametersInfo
      def call(args)
        AndroidPortWin32::Buffer.write(args[2], [0, 0, Graphics.width, Graphics.height].pack('l4'))
      end
    end
    class GetDC < AndroidPortWin32::ReturnOne; end
    class FillRect < AndroidPortWin32::ReturnOne; end
    class ReleaseDC < AndroidPortWin32::ReturnOne; end
    class SetWindowLong < AndroidPortWin32::ReturnOne; end
    class SetWindowPos < AndroidPortWin32::ReturnOne; end
    class ShowWindow < AndroidPortWin32::ReturnOne; end
    class UpdateWindow < AndroidPortWin32::ReturnOne; end
    class SendInput < AndroidPortWin32::ReturnZero; end
    class MapVirtualKeyEx
      def call(args) = args[0]
    end
    class ToUnicodeEx < AndroidPortWin32::ReturnZero; end
    class GetKeyboardLayout < AndroidPortWin32::ReturnZero; end
    class SetKeyboardState < AndroidPortWin32::ReturnOne; end
    class OpenClipboard < AndroidPortWin32::ReturnZero; end
    class CloseClipboard < AndroidPortWin32::ReturnOne; end
    class EmptyClipboard < AndroidPortWin32::ReturnOne; end
    class GetClipboardData < AndroidPortWin32::ReturnZero; end
    class SetClipboardData < AndroidPortWin32::ReturnZero; end
  end

  module Gdi32
    class CreateSolidBrush < AndroidPortWin32::ReturnOne; end
    class DeleteObject < AndroidPortWin32::ReturnOne; end
  end

  module Kernel32
    class RtlMoveMemory < AndroidPortWin32::ReturnZero; end
    class GlobalAlloc < AndroidPortWin32::ReturnZero; end
    class GlobalLock < AndroidPortWin32::ReturnZero; end
    class GlobalUnlock < AndroidPortWin32::ReturnZero; end
    class LstrlenA < AndroidPortWin32::ReturnZero; end
    class LstrcpyA < AndroidPortWin32::ReturnZero; end
  end

  module XINPUT1_3
    class XInputSetState
      def call(_args) = 1167
    end
    class XInputGetState
      def call(args)
        AndroidPortWin32::Buffer.write(args[1], "\0" * 16)
        1167
      end
    end
  end
  XINPUT9_1_0 = XINPUT1_3
end

class Win32API
  alias_method :android_port_lona_initialize, :initialize

  def initialize(dll, func, *args)
    android_port_lona_initialize(dll, func, *args)
    return if @mkxp_wrap_impl || @mkxp_native_available
    raise RuntimeError, "[Win32API] unsupported LonaRPG binding [#{dll}:#{func}]"
  end

  # MiniFFI defines Call as an alias before win32_wrap/kgl2_wrap replace call.
  # Dispatch dynamically so RGSS scripts using the capitalized API still reach
  # the audited Ruby implementations instead of the original native FFI entry.
  def Call(*args)
    call(*args)
  end
end
