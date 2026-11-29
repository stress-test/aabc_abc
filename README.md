# PianoBot 2.1

App Android tự đánh đàn (3 hàng × 7 phím trắng (21 phím)) theo bài hát.

- Thêm **nhiều bài** cùng lúc: file MIDI hoặc **MP3/M4A/WAV** (tự nhận diện nốt bằng Basic Pitch ngay trên máy).
- Mỗi bài có **cài đặt riêng** (track, số nốt cùng lúc, lọc nốt nhẹ, giãn nhịp, dịch giọng, tốc độ).
- Nút **Tự tối ưu**: chọn bản sắp xếp đầy đủ nhất mà vẫn đánh kịp.
- Bảng điều khiển nổi trong game: bài trước/sau, phát/dừng, tua, tốc độ, căn phím, kéo di chuyển.

## Mới ở 2.1
- **Ghép phổ giấy + MIDI bằng AI** (mục 3 trong app): chọn ảnh/PDF phổ + file MIDI, AI (Claude) đọc phổ, app căn chỉnh với MIDI rồi sửa nốt sai quãng tám/nửa cung và thêm nốt MIDI còn thiếu. Kết quả là bài mới, bài gốc giữ nguyên. Chọn AI: **Gemini** (khóa miễn phí ở aistudio.google.com, có giới hạn lượt gọi) hoặc **Claude** (trả phí). Cần mạng.
  - Mức **Nhẹ** (mặc định): chỉ thêm nốt thiếu. **Chuẩn**: thêm + sửa cao độ theo phổ. **Nghiêm**: thêm + sửa + bỏ nốt MIDI không có trong phổ (chỉ nên dùng khi AI đọc phổ rất sạch).
  - Văn bản AI đọc được lưu cùng bài (`songs/<id>.omr.txt`) để kiểm tra.
- **Bù độ trễ**: bấm sớm hơn 0-120 ms để khớp nhịp trong game.
- Hẹn giờ bấm chính xác hơn (trước đây có thể lệch tới 40 ms); gộp 2 lần bấm cách nhau dưới 40 ms vì lần bấm mới hủy lần đang chạy.
- File MIDI dạng format 0 giờ tách track theo channel.

## Build APK bằng GitHub
1. Tải toàn bộ file lên repo (giữ thư mục `.github`).
2. Tab **Actions** → **Build APK** → tải artifact `PianoBot-APK`.

## Dùng
1. Mở app: bật Trợ năng, cấp quyền hiện trên ứng dụng khác.
2. ➕ Thêm bài, chọn bài trong danh sách, chỉnh cài đặt nếu cần.
3. Bấm "Hiện bảng điều khiển nổi", mở game, mở bàn phím đàn, bấm **Căn phím** (chạm giữa phím DO hàng trên cùng rồi XI hàng dưới cùng), bấm ▶.

Mô hình nhận diện nốt: Basic Pitch của Spotify (Apache-2.0), xem NOTICE.md.
