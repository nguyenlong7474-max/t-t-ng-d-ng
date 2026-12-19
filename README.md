# Quản lý ứng dụng nền (BgManager)

App Android siêu nhẹ: quét ứng dụng đang chạy nền, đề xuất cái nên tắt, tắt (Buộc dừng) và quản lý.

## 1. Build ra APK (không cần cài Android Studio)
1. Tạo repo mới trên GitHub, tải toàn bộ thư mục này lên (giữ nguyên thư mục `.github`).
2. Vào tab **Actions** → chạy workflow **Build APK** (hoặc nó tự chạy sau khi push).
3. Khi xong, mở lần chạy đó → mục **Artifacts** → tải `BgManager-apk` → giải nén lấy file `.apk`.
4. Chép vào máy tính bảng, cài đặt (cho phép "cài từ nguồn không rõ").

## 2. Thiết lập Shizuku (1 lần, không cần root, Android 11+)
1. Cài app **Shizuku** (GitHub: RikkaApps/Shizuku/releases hoặc Google Play).
2. Cài đặt → Giới thiệu → bấm 7 lần vào "Số hiệu bản dựng" để bật Tuỳ chọn nhà phát triển.
3. Bật **Gỡ lỗi không dây**, kết nối Wi-Fi.
4. Mở Shizuku → "Pairing" ghép nối bằng mã → bấm **Start**.
5. Mở BgManager → nút **Shizuku** → cấp quyền.
Lưu ý: sau khi khởi động lại máy, cần Start lại Shizuku.

## 3. Cách dùng
- App tự quét khi mở. Mục màu đỏ "Nên tắt" được chọn sẵn → bấm nút dưới cùng để tắt.
- Chạm để chọn/bỏ chọn. Nhấn giữ: Tắt ngay, Bảo vệ, Hạn chế chạy nền, Thông tin.
- Nút "Quyền thống kê" (tuỳ chọn): giúp biết app nào mới dùng gần đây để đề xuất chính xác hơn.
- Bàn phím, màn hình chính, trợ năng, trình nghe thông báo, app đang mở và Shizuku luôn được giữ lại.

## 4. An toàn
- App không chạy nền, không có dịch vụ, không tự khởi động cùng máy, không xoá dữ liệu, không gỡ ứng dụng, không sửa hệ thống.
- "Tắt" = Buộc dừng (giống bấm "Buộc dừng" trong Cài đặt). Ứng dụng mở lại bình thường khi bạn bấm vào nó.
- Ứng dụng hệ thống/quan trọng (com.android.*, Google Play services, đồng hồ/báo thức, bàn phím, màn hình chính, trợ năng, quản trị thiết bị, Shizuku) bị khoá, không thể chọn tắt.
- Mọi lệnh Shizuku có giới hạn thời gian, không thể treo app.
- "Hạn chế chạy nền" có thể đảo ngược: nhấn giữ app → "Bỏ hạn chế", hoặc Cài đặt → Ứng dụng → (app) → Pin → chọn lại "Tối ưu hoá".
- Gặp sự cố bất kỳ: khởi động lại máy là đưa mọi thứ về trạng thái bình thường.
