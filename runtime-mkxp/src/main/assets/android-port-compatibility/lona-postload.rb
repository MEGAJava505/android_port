# Replace 32-bit pointer tricks after all game scripts have loaded, before rgss_main starts.
class Bitmap
  alias_method :initialize, :android_port_native_initialize

  def last_row_address = 0
  def bytesize = width * height * 4

  def get_data
    android_port_lona_swap_red_blue(raw_data)
  end

  def set_data(data)
    self.raw_data = android_port_lona_swap_red_blue(data.dup)
    self
  end

  def get_data_ptr
    data = get_data
    return data unless block_given?
    yield data
  end

  def export(filename)
    path = File.extname(filename).empty? ? "#{filename}.png" : filename
    to_file(path)
  end

  alias save export

  private

  def android_port_lona_swap_red_blue(data)
    raise ArgumentError, 'invalid Bitmap byte count' unless data.bytesize == bytesize
    (0...data.bytesize).step(4) do |offset|
      red = data.getbyte(offset)
      data.setbyte(offset, data.getbyte(offset + 2))
      data.setbyte(offset + 2, red)
    end
    data
  end
end
