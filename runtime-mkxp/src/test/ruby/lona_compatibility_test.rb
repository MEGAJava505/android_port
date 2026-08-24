# Host contract test for the APK-owned LonaRPG Ruby compatibility stack.
repository = File.expand_path('../../../..', __dir__)
local_assets = File.join(repository, 'runtime-mkxp/src/main/assets/android-port-compatibility')
upstream_assets = File.join(repository, 'third_party/src/mkxp-z/scripts/preload')

module System
  def self.is_windows? = false
  def self.puts(_message); end
end

module Graphics
  class << self
    attr_accessor :show_cursor, :fullscreen
  end
  def self.update; end
  def self.width = 640
  def self.height = 360
end

module Input
  MOUSELEFT = 1
  MOUSERIGHT = 2
  MOUSEMIDDLE = 3
  def self.raw_key_states = Array.new(512, false)
  def self.press?(_key) = false
  def self.mouse_x = 12
  def self.mouse_y = 34
end

class Bitmap
  attr_reader :width, :height

  def initialize(width, height)
    @width = width
    @height = height
    @raw_data = "\0" * (width * height * 4)
  end

  def raw_data = @raw_data.dup
  def raw_data=(data)
    @raw_data.replace(data)
  end
  def to_file(_path); end
end

class Win32API
  def initialize(*_args)
    raise RuntimeError, 'native Win32 unavailable in host contract test'
  end

  def call(*_args)
    raise RuntimeError, 'native Win32 unavailable in host contract test'
  end
end

def assert_contract(condition, message)
  raise message unless condition
end

load File.join(local_assets, 'lona-policy.rb')
load File.join(upstream_assets, 'win32_wrap.rb')
load File.join(local_assets, 'lona-win32.rb')
load File.join(upstream_assets, 'kgl2_wrap.rb')
load File.join(local_assets, 'lona-postload.rb')

assert_contract(Win32API::TOLERATE_ERRORS == false, 'Win32 errors must be strict')

unknown_failed = false
begin
  Win32API.new('notalibrary', 'not_a_function', '', 'i')
rescue RuntimeError
  unknown_failed = true
end
assert_contract(unknown_failed, 'unknown Win32 constructor did not fail closed')

optional_dll_failed = false
begin
  Win32API.new('ModScripts/PaletteChanger/BitmapChanger_Optimization.dll', 'add_setting', 'V', 'I')
rescue RuntimeError, NameError
  optional_dll_failed = true
end
assert_contract(optional_dll_failed, 'optional native optimization did not select fallback')

window = Win32API.new('user32', 'FindWindow', 'pp', 'i')
assert_contract(window.call('RGSS Player', 0) == 42, 'FindWindow shim failed')
assert_contract(window.Call('RGSS Player', 0) == 42, 'capitalized Win32API.Call bypassed shim')
rect = "\0" * 16
Win32API.new('user32', 'GetWindowRect', 'ip', 'i').call(42, rect)
assert_contract(rect.unpack('l4') == [0, 0, 640, 360], 'GetWindowRect shim failed')

xinput_state = "\xff" * 16
xinput = Win32API.new('XINPUT1_3', 'XInputGetState', 'IP', 'L')
assert_contract(xinput.call(0, xinput_state) == 1167, 'XInput fallback status failed')
assert_contract(xinput_state == "\0" * 16, 'XInput fallback buffer failed')

kgl_version = Win32API.new('System/KGL2.klib', 'kglVersion', '', 'i')
assert_contract(kgl_version.call == 200, 'KGL2 bridge failed')

bitmap = Bitmap.new(2, 2)
native_rgba = ([0x11, 0x22, 0x33, 0xff] * 4).pack('C*')
expected_bgra = ([0x33, 0x22, 0x11, 0xff] * 4).pack('C*')
bitmap.raw_data = native_rgba
data = bitmap.get_data
assert_contract(data == expected_bgra, 'Bitmap RGBA/BGRA conversion failed')
assert_contract(bitmap.get_data_ptr == expected_bgra, 'Bitmap pointer-view compatibility failed')
data.setbyte(0, 0x7f)
bitmap.set_data(data)
assert_contract(bitmap.get_data == data, 'Bitmap raw-data round trip failed')

puts 'LonaRPG compatibility Ruby contract passed'
