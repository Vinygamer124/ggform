# Form Smart

## Cấu hình Google Cloud (làm 1 lần)
1. console.cloud.google.com → tạo project.
2. Bật **Google Forms API** và **Google Drive API**.
3. Google Auth Platform: chọn External, thêm Gmail của bạn vào Test users.
4. Clients → Create → Android: package `vn.formsmart`, SHA-1 `16:FE:BE:F8:29:8B:8E:D0:E6:81:76:9A:2A:66:D3:75:7F:F7:09:01`

Không cần dán Client ID vào code.

## Build
`sh push.sh` → tab Actions → tải artifact `apk`.

Giữ repo private vì có chứa khóa ký debug.p12.

## Giới hạn của Forms API (dùng nút "Mở trên web")
Câu hỏi tải tệp lên (không tạo được), giao diện/màu/ảnh bìa, xác thực câu trả lời, xáo trộn, lời nhắn xác nhận, cộng tác viên.
