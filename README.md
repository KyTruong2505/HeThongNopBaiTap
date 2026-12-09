# Hệ thống nộp bài tập trực tuyến qua LAN

Hệ thống client-server (Java, TCP socket + TLS, UDP broadcast) cho phép sinh viên trong mạng LAN đăng nhập,
chọn bài tập và nộp tệp. Server kiểm tra **hạn nộp**, **định dạng**, **kích thước**, **tính toàn vẹn**,
lưu bài theo từng sinh viên và trả về **biên nhận xác nhận**. Giảng viên quản lý mọi thứ trên giao diện server.

Chỉ dùng JDK (Java 17 trở lên), không cần thư viện ngoài.

## Chạy nhanh

```sh
./build.sh            # Windows: build.bat   → tạo dist/server.jar, dist/client.jar
./run-server.sh       # Windows: run-server.bat  (máy giảng viên, mở giao diện quản trị)
./run-client.sh       # Windows: run-client.bat  (máy sinh viên)
```

Giao diện server hiển thị **địa chỉ LAN** và **vân tay TLS**. Trên client bấm **"Tìm server trong LAN"**
(UDP broadcast) hoặc nhập IP. Lần đầu kết nối, client hiện vân tay chứng chỉ để sinh viên so với màn hình giảng viên.
Để phát cho sinh viên chỉ cần chép `dist/client.jar`.

Tài khoản mẫu: `SV001`, `SV002`, `SV003`, mật khẩu `123456`.

> Tường lửa máy server cần mở **TCP 6789** và **UDP 5001**.

## Chức năng

### Sinh viên (client)
- Đăng nhập; tự tìm server trong LAN; kết nối mã hóa TLS với ghim vân tay chứng chỉ.
- Xem bài tập: hạn nộp, thời gian còn lại (theo giờ server), định dạng, dung lượng tối đa, số lần đã nộp.
- Nộp bài với thanh tiến trình và tốc độ truyền; nút **Dừng**; **tự kết nối lại và nộp tiếp** khi rớt mạng.
- Nhận biên nhận (mã biên nhận, thời gian, đường dẫn lưu, SHA-256); xem lịch sử nộp; đổi mật khẩu.

### Giảng viên (giao diện server)
| Tab | Chức năng |
|---|---|
| Tình hình nộp bài | Chọn bài tập → bảng toàn bộ sinh viên: đã nộp / chưa nộp, số lần, lần cuối, tệp. Mở bài nộp (nhấp đúp), mở thư mục, **xuất CSV** (mở được bằng Excel). Tự cập nhật khi có bài mới. |
| Bài tập | Thêm / sửa / xóa bài tập (tên, hạn nộp, định dạng, dung lượng, mô tả). |
| Sinh viên | Thêm, **nhập danh sách từ CSV**, đặt lại mật khẩu, xóa. |
| Nhật ký & kết nối | Nhật ký thời gian thực và danh sách client đang kết nối. |

Thanh trên cùng cho phép đổi **giới hạn tốc độ nhận mỗi client** ngay khi đang chạy, để một sinh viên không chiếm hết băng thông LAN.

Chạy `--nogui` để dùng console (lệnh `help`, `online`, `assignments`, `stats`, `limit`, `reload`, `quit`).

## Các bước kiểm tra khi nộp bài

1. **Trước khi nhận dữ liệu** (client chưa gửi byte nào nên từ chối ngay, không tốn băng thông):
   đã đăng nhập → bài tập tồn tại → tên tệp hợp lệ → đúng phần mở rộng → `0 < kích thước ≤ tối đa` → chưa quá hạn.
2. **Trong khi nhận**: ghi nối vào tệp tạm, tính SHA-256 trong lúc nhận, giới hạn tốc độ nếu có cấu hình.
3. **Sau khi nhận đủ**:
   - SHA-256 tính được phải **khớp với SHA-256 client khai báo**. Nếu khác thì tệp bị lỗi khi truyền và bị từ chối.
   - Chữ ký nội dung (magic bytes) phải khớp phần mở rộng: PDF, ZIP/DOCX/XLSX/PPTX, DOC, RAR, 7z, PNG, JPG;
     tệp mã nguồn hoặc văn bản không được chứa byte nhị phân. Nhờ vậy tệp `.exe` đổi tên thành `.pdf` bị chặn.
4. Chuyển vào thư mục lưu, ghi nhật ký, gửi biên nhận. Client đối chiếu SHA-256 trong biên nhận với tệp gốc.

## Bảo mật

| Nguy cơ | Biện pháp |
|---|---|
| Nghe lén mật khẩu và bài làm trên LAN | TLS (`SSLServerSocket`). Lần chạy đầu server tự tạo khóa RSA 2048 + chứng chỉ tự ký (`data/server.p12`) bằng `keytool`. |
| Máy khác giả mạo server (man-in-the-middle) | Client **ghim vân tay** SHA-256 của chứng chỉ ở lần đầu (giống SSH). Nếu sau này vân tay khác, client cảnh báo và mặc định không kết nối. Vân tay được kiểm tra **trước khi gửi mật khẩu**. |
| Lộ mật khẩu khi lộ tệp dữ liệu | Chỉ lưu `SHA-256(mssv:matkhau)`; so sánh bằng `MessageDigest.isEqual`. |
| Dò mật khẩu | Sai 5 lần thì đóng kết nối. |
| Ghi tệp ra ngoài thư mục lưu (`../../evil`) | Làm sạch tên tệp, kiểm tra đường dẫn đích nằm trong thư mục lưu. |
| Tệp giả định dạng / tệp lỗi | Kiểm tra magic bytes và SHA-256. |
| Chiếm tài nguyên | Thread pool tối đa 100 client, ngắt kết nối im lặng quá 15 phút, giới hạn tốc độ nhận. |

### Demo bằng Wireshark
1. Chạy `./run-server.sh --no-tls`, bỏ chọn "Mã hóa TLS" trên client, bắt gói trên cổng 6789
   (cùng máy thì chọn card `lo0`/Loopback) → thấy rõ `LOGIN`, MSSV, mật khẩu và nội dung tệp.
2. Chạy lại `./run-server.sh` (TLS) → chỉ thấy gói `TLSv1.3 Application Data` đã mã hóa.

## Nộp tiếp khi rớt mạng

- Client gửi kèm SHA-256 của tệp trong yêu cầu `SUBMIT`. Server dùng cặp (sinh viên, bài tập, SHA-256) để nhận ra
  "cùng một tệp" và trả về `READY <offset>`, trong đó offset là số byte đã nhận được từ lần trước.
- Client gửi tiếp từ vị trí `offset`. Phần đã nhận được giữ trong `submissions/.tmp/` tối đa 24 giờ.
- Mất kết nối khi đang gửi thì client tự thử lại 5 lần, mỗi lần cách 3 giây. Bấm **Dừng** rồi bấm "Nộp bài" lại cũng nộp tiếp được.
- Hạn nộp được xét theo **thời điểm bắt đầu nộp**: đã bắt đầu trước hạn mà rớt mạng thì vẫn được nộp tiếp.
  Điều này công bằng vì SHA-256 cố định nội dung tệp ngay từ lúc bắt đầu.
- Hai kết nối không được cùng ghi vào một tệp tải dở (khóa theo khóa của tệp tải dở).

**Demo trên một máy:** đặt giới hạn tốc độ 500 KB/s trên giao diện server, nộp tệp `.zip` khoảng 10 MB vào BT03,
rồi bấm **Dừng** (hoặc tắt server và bật lại). Sau đó bấm "Nộp bài" lại: thanh tiến trình hiện "nộp tiếp từ ...".

## Cách lưu trữ

```
data/
├── users.txt              # mssv|họ tên|sha256(mssv:matkhau)
├── assignments.txt        # mã|tên|hạn nộp|định dạng|MB tối đa|mô tả
└── server.p12             # khóa + chứng chỉ TLS (tự tạo, KHÔNG chia sẻ)
submissions/
├── submissions.log        # nhật ký: mỗi dòng một lần nộp
├── .tmp/                  # tệp đang tải dở (để nộp tiếp)
└── BT01/SV001/
    ├── v1_20261125-231407_baocao.pdf
    └── v2_20261125-231502_baocao.pdf   # nộp lại → phiên bản mới, không ghi đè
```

Tạo dòng sinh viên bằng dòng lệnh: `java -jar dist/server.jar --hash SV004 matkhau`.
Tệp CSV để nhập danh sách: mỗi dòng `mssv,họ tên,mật khẩu`.

**Tham số server:** `--port 6789` · `--data data` · `--storage submissions` · `--no-tls` ·
`--keystore-pass <mk>` · `--max-kbps <KB/s>` · `--nogui`

## Giao thức

TCP (bọc TLS nếu bật), dùng `DataInputStream`/`DataOutputStream`. Mỗi yêu cầu là một chuỗi lệnh (`writeUTF`)
kèm tham số; phản hồi bắt đầu bằng `OK`, `ERR` (kèm lý do) hoặc `READY`.

| Lệnh | Client → Server | Server → Client |
|---|---|---|
| `LOGIN` | mssv, mật khẩu | `OK` + họ tên / `ERR` + lý do |
| `LIST` | — | `OK` + giờ server + danh sách bài tập (kèm số lần đã nộp) |
| `SUBMIT` | mã bài, tên tệp, kích thước, SHA-256 | `READY` + offset / `ERR` + lý do |
| | *(nếu READY)* nội dung tệp từ byte `offset` | `OK` + biên nhận / `ERR` + lý do |
| `HISTORY` | — | `OK` + danh sách biên nhận của sinh viên |
| `CHANGE_PASSWORD` | mật khẩu cũ, mật khẩu mới | `OK` / `ERR` + lý do |
| `LOGOUT` | — | `OK`, đóng kết nối |

Tìm server: client gửi UDP broadcast `NOPBAI_DISCOVER` tới cổng 5001; server trả lời
`NOPBAI_SERVER|<cổng TCP>|<tên máy>|<1 = TLS, 0 = không>`.

```
Client                                   Server
  |---- TLS handshake ---------------------->|   (client kiểm tra vân tay đã ghim)
  |---- LOGIN SV001, ****** ---------------->|
  |<--- OK "Nguyễn Văn An" ------------------|
  |---- SUBMIT BT03, a.zip, 15728640, sha -->|   kiểm tra hạn / định dạng / dung lượng
  |<--- READY 6356992 -----------------------|   đã có sẵn 6 MB từ lần trước
  |==== 9371648 byte còn lại ===============>|   ghi nối + tính SHA-256 (+ giới hạn tốc độ)
  |<--- OK <biên nhận> ----------------------|   SHA-256 khớp, magic bytes đúng → lưu v2
```

## Cấu trúc mã nguồn

```
src/common/   Protocol, AssignmentInfo, SubmissionRecord, FileRules (kiểm tra định dạng), HashUtil
src/server/   ServerMain (tham số, khởi động), ServerCore (accept + thread pool), ClientHandler (xử lý 1 client),
              TlsSupport, DiscoveryResponder (UDP), UserStore, AssignmentStore, SubmissionStore,
              ServerFrame (giao diện giảng viên), Log
src/client/   ClientMain, LoginFrame, MainFrame (Swing), ServerConnection (TCP/TLS, nộp tiếp),
              CertificatePins (ghim vân tay), ServerDiscovery (UDP)
```

## Kiểm thử đã chạy

Bộ kiểm thử tự động gồm 34 trường hợp, chạy qua mạng thật với server TLS:
- đăng nhập sai, gửi lệnh khi chưa đăng nhập, khóa sau 5 lần sai;
- nộp hợp lệ và nộp lại;
- quá hạn, sai định dạng, quá dung lượng, tệp rỗng, tệp giả mạo định dạng, tệp mã nguồn chứa dữ liệu nhị phân;
- tên tệp tiếng Việt, path traversal;
- dừng giữa chừng rồi nộp tiếp, rớt mạng đột ngột rồi nộp tiếp, SHA-256 khai báo sai;
- vân tay chứng chỉ bị đổi (MITM), client không TLS kết nối tới server TLS;
- đổi mật khẩu;
- 10 client nộp đồng thời, khóa khi cùng một tệp được gửi từ 2 kết nối;
- tìm server qua UDP, giới hạn tốc độ.
