# Bộ câu hỏi bảo vệ đồ án: Hệ thống nộp bài tập qua LAN

Mỗi câu gồm **câu trả lời ngắn** (nói trong 20–40 giây) và **chỗ trong code** để mở ra khi giảng viên hỏi sâu.
Ở mỗi phần, các câu được đánh dấu ⭐ là câu gần như chắc chắn bị hỏi.

Mục lục:
1. [Kiến trúc tổng quan](#1-kiến-trúc-tổng-quan)
2. [Giao thức và socket](#2-giao-thức-và-socket)
3. [Đa luồng và đồng bộ](#3-đa-luồng-và-đồng-bộ)
4. [Truyền tệp, nộp tiếp, giới hạn tốc độ](#4-truyền-tệp-nộp-tiếp-giới-hạn-tốc-độ)
5. [Kiểm tra hạn nộp, định dạng, kích thước](#5-kiểm-tra-hạn-nộp-định-dạng-kích-thước)
6. [Bảo mật](#6-bảo-mật)
7. [Tìm server bằng UDP](#7-tìm-server-bằng-udp)
8. [Lưu trữ và xử lý lỗi](#8-lưu-trữ-và-xử-lý-lỗi)
9. [Câu hỏi tình huống](#9-câu-hỏi-tình-huống)
10. [Hạn chế và hướng phát triển](#10-hạn-chế-và-hướng-phát-triển)
11. [Kịch bản demo 7 phút](#11-kịch-bản-demo-7-phút)

---

## 1. Kiến trúc tổng quan

**⭐ 1.1. Hệ thống gồm những thành phần nào?**
Mô hình client-server, 3 gói:
- `common`: giao thức và các lớp dữ liệu dùng chung, như `AssignmentInfo`, `SubmissionRecord`, quy tắc kiểm tra tệp.
- `server`: nhận kết nối, xác thực, kiểm tra và lưu bài; có giao diện cho giảng viên.
- `client`: giao diện Swing cho sinh viên.

Client và server nói chuyện qua **TCP bọc TLS** ở cổng 6789. Riêng chức năng tìm server dùng **UDP broadcast** ở cổng 5001.

**1.2. Một lần nộp bài đi qua những bước nào?**
1. Client tính SHA-256 của tệp.
2. Client gửi `SUBMIT` gồm mã bài, tên tệp, kích thước và SHA-256.
3. Server kiểm tra: đã đăng nhập, bài tồn tại, tên tệp, phần mở rộng, kích thước, hạn nộp. Nếu đạt, server trả `READY` kèm offset.
4. Client gửi nội dung tệp.
5. Server ghi tệp tạm, tính SHA-256 trong lúc nhận, rồi so với SHA-256 client khai báo và kiểm tra magic bytes.
6. Server chuyển tệp vào thư mục của sinh viên, ghi nhật ký, rồi trả biên nhận.

Code: [ClientHandler.java:163](../src/server/ClientHandler.java#L163) (`handleSubmit`).

**1.3. Vì sao viết bằng Java thuần, không dùng framework?**
Môn học là lập trình mạng, nên em muốn tự làm phần socket: tự thiết kế giao thức, tự chia khung dữ liệu, tự quản lý luồng. Nếu dùng HTTP hay Spring thì framework làm hết phần đó. Ngoài ra, chỉ cần JDK nên chép `client.jar` sang máy nào trong phòng lab cũng chạy được.

**1.4. Vì sao không làm web (HTTP)?**
HTTP cũng chạy trên TCP. Làm web thì phần lõi môn học, như thiết kế giao thức, giữ kết nối, xử lý luồng byte, nộp tiếp và TLS, sẽ do thư viện làm thay. Tự xây giao thức cho em kiểm soát được từng byte, ví dụ từ chối tệp **trước khi** client gửi dữ liệu.

---

## 2. Giao thức và socket

**⭐ 2.1. Vì sao dùng TCP mà không dùng UDP để truyền tệp?**
Bài nộp phải **đủ và đúng thứ tự từng byte**. TCP đảm bảo tin cậy (có báo nhận và gửi lại), đúng thứ tự và có kiểm soát luồng. UDP có thể mất gói, đảo thứ tự, trùng gói; muốn dùng thì phải tự làm lại những thứ đó. UDP chỉ dùng ở chỗ hợp với nó: gửi broadcast tìm server, nơi mất một gói cũng không sao vì client chỉ việc tìm lại.

**⭐ 2.2. TCP là luồng byte, vậy làm sao biết một thông điệp kết thúc ở đâu?**
Em dùng **khung có tiền tố độ dài** (length-prefixed framing):
- Chuỗi gửi bằng `writeUTF`: 2 byte độ dài rồi tới nội dung UTF-8.
- Số dùng kích thước cố định: `writeLong` là 8 byte, `writeInt` là 4 byte.
- Nội dung tệp: gửi `long size` trước, sau đó đúng `size` byte.

Bên nhận đọc đúng số byte đã báo nên không bao giờ đọc lẫn sang thông điệp sau.

Code: [Protocol.java](../src/common/Protocol.java) (mô tả toàn bộ giao thức ở đầu tệp).

**⭐ 2.3. Tại sao có bước `READY`? Sao không gửi tệp luôn?**
Để server **từ chối sớm**. Nếu tệp quá hạn, sai định dạng hoặc quá dung lượng, server trả `ERR` ngay khi client chưa gửi byte nội dung nào, nên không tốn băng thông. Ví dụ tệp 500 MB sai định dạng sẽ bị chặn ngay, không phải truyền 500 MB rồi mới bị từ chối. `READY` còn mang theo offset để client biết gửi tiếp từ byte nào.

**2.4. Sau khi đã gửi `READY`, nếu tệp sai thì server làm gì?**
Server vẫn **đọc hết** `size` byte rồi mới trả `ERR`. Nếu dừng đọc giữa chừng, các byte tệp còn lại trong luồng sẽ bị hiểu nhầm là lệnh tiếp theo, làm hỏng đồng bộ. Kiểm thử "path traversal trên cùng kết nối" chứng minh: sau một lần bị từ chối, kết nối vẫn dùng tiếp được.

**2.5. Vì sao dùng `BufferedOutputStream` và phải `flush()`?**
Nếu không có bộ đệm, mỗi lời gọi `writeUTF` hay `writeLong` có thể thành một gói TCP nhỏ. Bộ đệm 64 KB gom lại thành ít lời gọi hệ thống hơn. `flush()` ở cuối mỗi yêu cầu hoặc phản hồi để dữ liệu thực sự được gửi đi; quên `flush()` thì hai bên chờ nhau mãi (deadlock).

**2.6. `setTcpNoDelay(true)` để làm gì?**
Để tắt thuật toán Nagle. Nagle giữ các gói nhỏ lại để gộp, có thể gây trễ khoảng 40–200 ms với kiểu hỏi-đáp ngắn như `LOGIN` hay `LIST`. Vì em đã tự gom bằng bộ đệm và chủ động `flush()`, nên tắt Nagle cho phản hồi nhanh hơn.
Code: [ServerCore.java:41](../src/server/ServerCore.java#L41), [ServerConnection.java:130](../src/client/ServerConnection.java#L130).

**2.7. `setSoTimeout` dùng ở đâu, tại sao?**
- Server: 15 phút. Client im lặng quá lâu (treo, rút dây mạng) thì giải phóng luồng.
- Client: 60 giây khi chờ phản hồi, 15 giây cho bắt tay TLS.

Nếu không đặt timeout, một kết nối "chết" sẽ giữ một luồng mãi mãi.
Code: [ClientHandler.java:56](../src/server/ClientHandler.java#L56).

**2.8. Server phân biệt các lệnh thế nào?**
Mỗi yêu cầu bắt đầu bằng tên lệnh dạng chuỗi. Server dùng `switch` để gọi hàm xử lý tương ứng. Lệnh lạ thì trả `ERR` và đóng kết nối, vì không biết lệnh đó kèm bao nhiêu byte nên không thể đọc tiếp an toàn.
Code: [ClientHandler.java:68-74](../src/server/ClientHandler.java#L68-L74).

**2.9. `ServerSocket(port, 50)`: số 50 là gì?**
Là **backlog**, độ dài hàng đợi các kết nối đã bắt tay TCP xong nhưng chưa được `accept()`. Nếu 50 sinh viên cùng bấm đăng nhập một lúc, hệ điều hành giữ họ trong hàng đợi thay vì từ chối.

---

## 3. Đa luồng và đồng bộ

**⭐ 3.1. Server phục vụ nhiều sinh viên cùng lúc thế nào?**
Một luồng riêng chạy `accept()`. Mỗi kết nối được giao cho một `ClientHandler` chạy trong **thread pool** cố định 100 luồng (`Executors.newFixedThreadPool`).
Code: [ServerCore.java:31-43](../src/server/ServerCore.java#L31-L43).
Đã kiểm thử 10 client TLS nộp đồng thời: tất cả thành công, số phiên bản liên tục từ 1 đến 12, không trùng.

**⭐ 3.2. Sao dùng thread pool mà không `new Thread()` cho mỗi client?**
- Tạo và hủy luồng tốn kém; pool tái sử dụng luồng.
- **Giới hạn tài nguyên**: không ai mở 10.000 kết nối làm sập server được, vì quá 100 thì kết nối phải xếp hàng.
- Khi tắt server chỉ cần gọi `shutdownNow()`.

**3.3. Kết nối thứ 101 thì sao?**
Kết nối vẫn được `accept()` nhưng nằm chờ trong hàng đợi của pool cho tới khi có luồng rảnh. Phía client sẽ hết thời gian chờ bắt tay TLS (15 giây) hoặc chờ phản hồi (60 giây). Với một lớp học, 100 là dư. Muốn hàng nghìn kết nối thì chuyển sang NIO (xem 10.3).

**⭐ 3.4. Dữ liệu dùng chung giữa các luồng được bảo vệ thế nào?**
- `SubmissionStore.save()` nằm trong khối `synchronized`, nên hai bài nộp cùng lúc không bị trùng số phiên bản, và hai dòng nhật ký không bị ghi xen nhau.
  Code: [SubmissionStore.java:130](../src/server/SubmissionStore.java#L130).
- `UserStore` và `AssignmentStore` dùng kiểu **sao chép khi ghi** (copy-on-write): đọc thì không cần khóa (biến `volatile` trỏ tới một map bất biến), ghi thì `synchronized`, tạo map mới, ghi tệp rồi đổi tham chiếu.
- Danh sách phiên kết nối dùng `ConcurrentHashMap.newKeySet()`.

**3.5. Nếu bỏ `synchronized` ở `save()` thì lỗi gì xảy ra?**
Lỗi tranh chấp (race condition). Hai luồng cùng đếm thấy "đã có 3 lần nộp", cùng đặt phiên bản là 4, cùng tạo tệp `v4_...`, và một bài bị ghi đè hoặc nhật ký bị sai.

**3.6. Hai kết nối cùng gửi một tệp thì sao?**
Server có khóa theo (sinh viên, bài, SHA-256) bằng `tryLock`. Kết nối thứ hai nhận `ERR "đang được tải lên từ một kết nối khác"`, để hai luồng không cùng ghi vào một tệp tạm.
Code: [SubmissionStore.java:98](../src/server/SubmissionStore.java#L98). Có kiểm thử riêng cho trường hợp này.

**3.7. Vì sao các phương thức trong `ServerConnection` (client) đều `synchronized`?**
Giao thức là hỏi-đáp tuần tự trên **một** socket. Nếu hai luồng (ví dụ "Làm mới" và "Nộp bài") cùng ghi vào socket, các byte sẽ lẫn vào nhau. `synchronized` đảm bảo mỗi lúc chỉ có một yêu cầu.

**⭐ 3.8. Vì sao giao diện không bị đứng khi đang gửi tệp?**
Mọi thao tác mạng chạy trong `SwingWorker` (luồng nền). Luồng giao diện (EDT) chỉ cập nhật thanh tiến trình qua `publish()` và `process()`. Nếu chạy mạng trên EDT, cửa sổ sẽ treo cho tới khi gửi xong.
Code: [MainFrame.java:309](../src/client/MainFrame.java#L309).

---

## 4. Truyền tệp, nộp tiếp, giới hạn tốc độ

**4.1. Tệp được gửi thế nào? Có đọc cả tệp vào RAM không?**
Không. Tệp được gửi **theo từng khối 64 KB**, vừa đọc vừa gửi. Server cũng vừa nhận vừa ghi ra đĩa và tính SHA-256 theo từng khối. Nhờ vậy tệp 1 GB cũng chỉ tốn khoảng 64 KB bộ nhớ.

**⭐ 4.2. Rớt mạng giữa chừng thì sao? (nộp tiếp)**
- Client gửi kèm SHA-256 của tệp. Server dùng (sinh viên, bài, SHA-256) để nhận ra "đây là cùng một tệp" và **giữ phần đã nhận** trong `submissions/.tmp/` tối đa 24 giờ.
- Lần nộp sau, server trả `READY <offset>`. Client dùng `FileChannel.position(offset)` và chỉ gửi phần còn lại.
- Client tự kết nối lại và thử 5 lần, mỗi lần cách 3 giây. Bấm **Dừng** rồi nộp lại cũng nộp tiếp được.

Code: [ClientHandler.java:205-264](../src/server/ClientHandler.java#L205-L264), [ServerConnection.java:257](../src/client/ServerConnection.java#L257).
Kiểm thử: dừng ở 6 MB của tệp 15 MB thì lần sau chỉ gửi 9 MB còn lại; ngắt socket đột ngột ở 50% thì nộp tiếp đúng từ 50%.

**4.3. Nộp tiếp xong, làm sao biết tệp ghép lại đúng?**
Server tính lại SHA-256 trên **toàn bộ** tệp (phần cũ đọc lại từ đĩa, phần mới tính trong lúc nhận) và so với SHA-256 client khai báo ban đầu. Khác nhau thì xóa phần tạm và báo nộp lại.
Code: [ClientHandler.java:270](../src/server/ClientHandler.java#L270).

**4.4. Sinh viên sửa tệp rồi nộp lại thì có bị ghép nhầm với phần cũ không?**
Không. Nội dung khác thì SHA-256 khác, nên khóa nhận diện khác, và server bắt đầu từ offset 0.

**4.5. Sao phải tính SHA-256 trước khi gửi? Tệp lớn có chậm không?**
Có tốn thời gian: đọc tệp một lượt, khoảng vài trăm MB/s, và giao diện có hiển thị tiến trình. Đổi lại được hai thứ: (1) nhận diện tệp để nộp tiếp, (2) server tự kiểm tra toàn vẹn chứ không chỉ tin client.

**⭐ 4.6. Giới hạn tốc độ để làm gì, hoạt động ra sao?**
Trong phòng lab, nếu 40 sinh viên cùng nộp tệp lớn, một máy có thể chiếm hết băng thông. Server tính "đáng lẽ đến giờ chỉ được nhận X byte"; nếu nhận nhanh hơn thì `sleep` đúng phần chênh lệch.
Khi server ngừng đọc, bộ đệm nhận TCP đầy dần, cửa sổ TCP (receive window) co lại, và client tự gửi chậm lại. Đó là **kiểm soát luồng** của TCP, không cần thêm lệnh nào trong giao thức.
Code: [ClientHandler.java:307](../src/server/ClientHandler.java#L307). Kiểm thử: tệp 4 MB với giới hạn 2000 KB/s mất 2,08 giây.

**4.7. Tốc độ hiển thị trên client có chính xác không?**
Gần đúng. Client đếm byte đã ghi vào bộ đệm socket, nên sẽ hơi nhanh hơn thực tế một chút ở đầu (bằng kích thước bộ đệm gửi), sau đó khớp với tốc độ server cho phép.

---

## 5. Kiểm tra hạn nộp, định dạng, kích thước

**⭐ 5.1. Client đã kiểm tra rồi, sao server phải kiểm tra lại?**
**Không bao giờ tin client.** Client có thể bị sửa, hoặc ai đó tự viết chương trình gửi thẳng lệnh `SUBMIT`. Kiểm tra ở client chỉ để sinh viên thấy cảnh báo sớm. **Server mới quyết định.** Khi demo có thể cố tình bấm "Vẫn gửi" để cho thấy server chặn.

**⭐ 5.2. Hạn nộp tính theo đồng hồ của ai?**
Theo **đồng hồ server**. Nếu tính theo máy sinh viên, chỉ cần chỉnh giờ máy là nộp trễ được. Client nhận giờ server qua lệnh `LIST` để hiển thị "còn lại bao lâu" cho đúng, kể cả khi máy sinh viên chạy sai giờ.

**⭐ 5.3. Đang nộp thì hết hạn, có được chấp nhận không?**
Có, nếu **bắt đầu nộp trước hạn**. Hạn được xét tại thời điểm server nhận yêu cầu `SUBMIT` đầu tiên, thời điểm đó được lưu lại để dùng khi nộp tiếp. Như vậy là công bằng: SHA-256 đã cố định nội dung tệp từ lúc bắt đầu, nên sinh viên không thể sửa bài sau hạn.
Code: [ClientHandler.java:222](../src/server/ClientHandler.java#L222).

**⭐ 5.4. Kiểm tra định dạng thế nào? Đổi đuôi `.exe` thành `.pdf` được không?**
Hai lớp:
1. Phần mở rộng phải nằm trong danh sách cho phép của bài.
2. **Magic bytes**: vài byte đầu tệp phải khớp với định dạng. PDF bắt đầu bằng `%PDF`; ZIP, DOCX, XLSX, PPTX bắt đầu bằng `PK\x03\x04`; ngoài ra còn kiểm tra RAR, 7z, PNG, JPG, DOC. Tệp mã nguồn hoặc văn bản không được chứa byte `0x00`.

Tệp `.exe` bắt đầu bằng `MZ` nên bị chặn. Đã có kiểm thử cho trường hợp này.
Code: [FileRules.java](../src/common/FileRules.java), gọi tại [ClientHandler.java:276](../src/server/ClientHandler.java#L276).

**5.5. Magic bytes có chống được mọi trường hợp không?**
Không. Nó chỉ chặn đổi tên sai định dạng. Một tệp ZIP chứa virus vẫn có magic bytes đúng. Muốn hơn thì phải quét bằng phần mềm diệt virus, nằm ngoài phạm vi đồ án.

**5.6. Kiểm tra kích thước trước hay sau khi nhận?**
**Trước**, dựa trên kích thước client khai báo. Ngoài ra server **chỉ đọc đúng số byte đã khai báo**, nên client có khai báo 1 KB rồi gửi 1 GB thì server cũng chỉ đọc 1 KB. Phần thừa bị hiểu là lệnh không hợp lệ, server trả `ERR` và đóng kết nối.

---

## 6. Bảo mật

**⭐ 6.1. Không có TLS thì nguy hiểm thế nào?**
Ai cùng mạng LAN chạy Wireshark cũng thấy **mật khẩu dạng bản rõ** và nội dung bài làm. Em demo được chuyện này: chạy server với `--no-tls`, bắt gói ở cổng 6789 là thấy `LOGIN SV001 123456`; bật TLS thì chỉ còn thấy `Application Data` đã mã hóa.

**⭐ 6.2. TLS hoạt động thế nào trong hệ thống?**
- Lần chạy đầu, server dùng `keytool` (có sẵn trong JDK) để tạo cặp khóa RSA 2048 bit và chứng chỉ tự ký, lưu trong `data/server.p12`.
- Server dùng `SSLServerSocket`. Client và server bắt tay TLS 1.3, thống nhất khóa phiên, rồi mọi dữ liệu sau đó được mã hóa và chống sửa đổi.
- Giao thức ứng dụng giữ nguyên: TLS chỉ là một lớp bọc quanh socket.

Code: [TlsSupport.java](../src/server/TlsSupport.java), [ServerConnection.java:106](../src/client/ServerConnection.java#L106).

**⭐ 6.3. Chứng chỉ tự ký thì client tin thế nào? Có bị giả mạo server không?**
Không có CA (tổ chức cấp chứng chỉ) nên em dùng **ghim chứng chỉ theo kiểu "tin ở lần đầu"**, giống SSH:
- Lần đầu, client hiện **vân tay SHA-256** của chứng chỉ. Sinh viên so với vân tay trên màn hình máy giảng viên rồi bấm Đồng ý; client lưu lại.
- Những lần sau, vân tay phải khớp. Nếu một máy khác giả làm server (tấn công man-in-the-middle), vân tay sẽ khác, client cảnh báo và mặc định không kết nối.
- Vân tay được kiểm tra **trước khi gửi mật khẩu**.

Code: [CertificatePins.java](../src/client/CertificatePins.java), [ServerConnection.java:120](../src/client/ServerConnection.java#L120). Có kiểm thử "vân tay đổi thì bị chặn".

**6.4. Điểm yếu của cách "tin ở lần đầu"?**
Nếu kẻ tấn công có mặt **ngay lần kết nối đầu tiên** và sinh viên bấm Đồng ý mà không so vân tay, thì client sẽ ghim chứng chỉ giả. Cách khắc phục: giảng viên chiếu vân tay lên màn hình, hoặc đóng gói sẵn chứng chỉ server vào `client.jar` trước khi phát cho sinh viên.

**6.5. `AcceptForPinningTrustManager` chấp nhận mọi chứng chỉ, có nguy hiểm không?**
Nó chỉ chấp nhận **trong lúc bắt tay**, vì chứng chỉ tự ký sẽ bị bộ kiểm tra mặc định theo CA từ chối. Quyết định tin hay không nằm ở bước so vân tay ngay sau đó, và chưa byte dữ liệu ứng dụng nào được gửi trước bước này. Nếu chỉ chấp nhận mà không ghim vân tay thì đúng là lỗ hổng.
Code: [ServerConnection.java:307](../src/client/ServerConnection.java#L307).

**⭐ 6.6. Mật khẩu được lưu thế nào?**
Không lưu bản rõ, chỉ lưu `SHA-256(mssv + ":" + mật khẩu)`. MSSV đóng vai trò "muối" (salt) riêng cho từng người, nên hai sinh viên cùng mật khẩu vẫn có mã băm khác nhau. Khi so sánh, em dùng `MessageDigest.isEqual` (thời gian so sánh không phụ thuộc dữ liệu) để không lộ thông tin qua thời gian phản hồi.
Code: [UserStore.java:58-60](../src/server/UserStore.java#L58-L60).

**6.7. SHA-256 có đủ an toàn để băm mật khẩu không?**
*Trả lời trung thực:* chưa tối ưu. SHA-256 tính rất nhanh, nên nếu lộ tệp `users.txt`, kẻ tấn công thử được hàng tỷ mật khẩu mỗi giây. Chuẩn hơn là dùng hàm băm chậm có muối ngẫu nhiên, như **PBKDF2** (`PBKDF2WithHmacSHA256` có sẵn trong JDK), bcrypt hoặc Argon2. Đây là một hướng cải tiến.

**6.8. Chống dò mật khẩu thế nào?**
Sai 5 lần trên một kết nối thì server đóng kết nối, và mọi lần thất bại đều được ghi nhật ký kèm IP.
*Hạn chế:* kẻ tấn công có thể mở kết nối mới để thử tiếp. Cải tiến: đếm số lần sai theo IP hoặc tài khoản, và tạm khóa trong vài phút.

**⭐ 6.9. Path traversal là gì, chặn ra sao?**
Là kiểu tấn công gửi tên tệp như `../../../etc/passwd` để ghi ra ngoài thư mục lưu. Em chặn bằng hai lớp:
1. `sanitizeFileName` bỏ hết phần đường dẫn, ký tự đặc biệt và dấu chấm ở đầu tên.
2. Sau khi ghép đường dẫn, kiểm tra `target.normalize().startsWith(root)`.

Kiểm thử: gửi `../../../../evil.pdf` thì tệp được lưu tại `BT01/SV003/v1_..._evil.pdf`.
Code: [SubmissionStore.java:136](../src/server/SubmissionStore.java#L136), [SubmissionStore.java:208](../src/server/SubmissionStore.java#L208).

**6.10. Sinh viên A có xem hoặc nộp thay cho sinh viên B được không?**
Không. MSSV dùng khi lưu bài lấy từ **phiên đăng nhập trên server**, không lấy từ tham số client gửi. Lệnh `HISTORY` cũng chỉ trả bài của chính người đang đăng nhập.

**6.11. Server có chống tấn công từ chối dịch vụ (DoS) không?**
Ở mức cơ bản: giới hạn 100 luồng, ngắt kết nối im lặng quá 15 phút, giới hạn dung lượng tệp theo từng bài, giới hạn tốc độ nhận, giới hạn độ dài tên tệp. Không chống được tấn công quy mô lớn như SYN flood; việc đó thuộc tầng mạng hoặc tường lửa.

---

## 7. Tìm server bằng UDP

**⭐ 7.1. Chức năng "Tìm server trong LAN" hoạt động thế nào?**
1. Client gửi gói UDP `NOPBAI_DISCOVER` tới địa chỉ broadcast `255.255.255.255` và địa chỉ broadcast của từng card mạng, cổng 5001.
2. Server lắng nghe cổng 5001 và trả lời trực tiếp (unicast) về client: `NOPBAI_SERVER|6789|<tên máy>|1`. Số `1` nghĩa là server dùng TLS.
3. Client lấy IP từ địa chỉ nguồn của gói trả lời.

Code: [ServerDiscovery.java](../src/client/ServerDiscovery.java), [DiscoveryResponder.java](../src/server/DiscoveryResponder.java).

**7.2. Vì sao chỗ này dùng UDP?**
TCP là kết nối một-một, phải biết địa chỉ đích trước. Broadcast ("ai là server thì trả lời") chỉ làm được bằng UDP.

**7.3. Hạn chế của broadcast?**
Router không chuyển tiếp broadcast, nên chỉ tìm được server **trong cùng mạng con** (subnet). Mạng Wi-Fi của trường đôi khi chặn broadcast hoặc cô lập các máy với nhau (client isolation). Khi đó vẫn nhập IP bằng tay được, vì chức năng tìm server chỉ để tiện.

**7.4. Gói trả lời bị mất thì sao?**
Client chờ 1,5 giây rồi báo không tìm thấy, sinh viên bấm tìm lại. Không cần cơ chế tin cậy vì gói rất nhỏ và chỉ để tiện.

---

## 8. Lưu trữ và xử lý lỗi

**8.1. Bài được lưu ở đâu, đặt tên thế nào?**
Theo đường dẫn `submissions/<mã bài>/<mssv>/v<lần nộp>_<thời gian>_<tên tệp>`. Nộp lại thì tạo **phiên bản mới**, không ghi đè, để giảng viên xem được lịch sử. Mỗi lần nộp được ghi một dòng vào `submissions.log`, gồm mã biên nhận, MSSV, bài, tên tệp, đường dẫn, kích thước, SHA-256, thời gian và lần nộp.

**8.2. Server sập khi đang lưu thì có hỏng dữ liệu không?**
- Tệp nhận về được ghi vào thư mục tạm trước, xong mới **chuyển nguyên khối** (`ATOMIC_MOVE`) sang thư mục chính. Nhờ vậy không bao giờ có tệp "ghi dở" trong thư mục bài nộp.
- Tệp `users.txt` và `assignments.txt` được ghi ra tệp `.tmp` rồi mới thay thế tệp thật.
- Đang nhận dở thì phần đã nhận vẫn nằm trong `.tmp/`, và sinh viên nộp tiếp được sau khi server chạy lại.

Code: [SubmissionStore.java:138](../src/server/SubmissionStore.java#L138).

**8.3. Mã biên nhận được tạo thế nào, có trùng không?**
`NB` + thời gian (`yyMMddHHmmss`) + 6 ký tự đầu của `SHA-256(mssv|mã bài|lần nộp|sha tệp)`. Vì bộ (mssv, bài, lần nộp) là duy nhất nên mã không trùng.
*Chi tiết:* bản đầu chỉ lấy SHA-256 của tệp, nên nộp cùng một tệp hai lần trong cùng một giây bị trùng mã. Bộ kiểm thử phát hiện lỗi này và em đã sửa.

**8.4. Sao lưu trong tệp văn bản mà không dùng cơ sở dữ liệu?**
Vì trọng tâm môn học là mạng. Tệp văn bản dễ xem, dễ sao lưu và không cần cài thêm gì. Phần đồng bộ ghi đã được xử lý (mục 3.4). Nếu mở rộng lên nhiều lớp hoặc nhiều môn thì nên chuyển sang SQLite hoặc MySQL (xem 10.2).

**8.5. Client phân biệt lỗi nghiệp vụ và lỗi mạng thế nào?**
- `ServerException`: server trả `ERR` (sai mật khẩu, quá hạn...). Kết nối vẫn dùng tiếp được, client hiện lý do.
- `IOException`: mất kết nối. Client tự kết nối lại và đăng nhập lại; không được thì đưa về màn hình đăng nhập.

---

## 9. Câu hỏi tình huống

**9.1. Hai sinh viên nộp tệp cùng tên `baocao.pdf`?**
Không xung đột, vì mỗi sinh viên có thư mục riêng và tên tệp được thêm tiền tố phiên bản và thời gian.

**9.2. Tắt server giữa lúc sinh viên đang nộp?**
Client báo mất kết nối, tự thử lại 5 lần. Bật server lại trong khoảng 15 giây thì client nộp tiếp từ chỗ dừng. Lâu hơn thì sinh viên bấm nộp lại, phần đã gửi vẫn được giữ 24 giờ.

**9.3. Rút dây mạng máy sinh viên?**
Tương tự câu 9.2. Phía server, `read()` báo lỗi hoặc hết thời gian chờ, luồng xử lý kết thúc, phần đã nhận được giữ lại.

**9.4. Giảng viên đổi hạn nộp khi server đang chạy?**
Áp dụng ngay cho yêu cầu tiếp theo, vì server đọc danh sách bài tập mới nhất mỗi lần xử lý. Client thấy hạn mới sau khi bấm "Làm mới".

**9.5. Giảng viên xóa bài tập đã có người nộp?**
Sinh viên không thấy và không nộp được bài đó nữa. Các tệp đã nộp **vẫn giữ nguyên** trên đĩa; giao diện có cảnh báo trước khi xóa.

**9.6. Đồng hồ máy server bị sai?**
Hạn nộp sẽ bị lệch theo đúng mức sai đó. Server là "nguồn thời gian chuẩn", nên máy server cần đồng bộ giờ qua NTP. Đây là giả định hợp lý vì máy giảng viên do giảng viên quản lý.

**9.7. Hai sinh viên đăng nhập cùng một tài khoản?**
Được phép (ví dụ một sinh viên dùng hai máy). Bài nộp vẫn đúng chủ, phiên bản vẫn không trùng nhờ `synchronized`. Có thể bổ sung giới hạn một phiên cho mỗi tài khoản nếu cần.

**9.8. Tệp lớn hơn 2 GB?**
Giao thức dùng `long` (8 byte) cho kích thước nên không bị giới hạn 2 GB. Giới hạn thực tế là dung lượng tối đa giảng viên đặt cho từng bài, tối đa 4 GB theo giao diện.

---

## 10. Hạn chế và hướng phát triển

Nói thẳng các hạn chế thường được đánh giá cao hơn là bị giảng viên tự tìm ra.

| Hạn chế | Hướng cải tiến |
|---|---|
| Băm mật khẩu bằng SHA-256 (nhanh) | PBKDF2 hoặc bcrypt với muối ngẫu nhiên |
| Chỉ chặn dò mật khẩu trên từng kết nối | Đếm số lần sai theo IP hoặc tài khoản, tạm khóa |
| "Tin ở lần đầu" có rủi ro ngay lần kết nối đầu | Đóng gói sẵn chứng chỉ vào `client.jar` |
| Mỗi kết nối một luồng, tối đa 100 | Java NIO (`Selector`) hoặc luồng ảo (virtual threads, Java 21) |
| Lưu bằng tệp văn bản | SQLite hoặc MySQL, quản lý nhiều lớp và môn học |
| Mô tả bài tập gửi bằng `writeUTF`, tối đa 65.535 byte | Gửi kèm độ dài `int` cho trường dài, hoặc giới hạn độ dài khi nhập |
| Tìm server chỉ trong cùng mạng con | Multicast, hoặc cấu hình sẵn địa chỉ server |
| Chưa có thông báo đẩy khi có bài mới | Thêm kênh server gửi sự kiện (push) qua kết nối đang mở |
| Chưa chấm điểm hoặc nhận xét | Thêm lệnh trả điểm và nhận xét cho sinh viên |

**10.1. Nếu có thêm thời gian, em làm gì trước?**
PBKDF2 cho mật khẩu (dễ, tăng bảo mật thật sự), rồi tới chấm điểm và nhận xét, vì đó là nhu cầu thực của giảng viên.

**10.2. Sao chưa dùng cơ sở dữ liệu?** Xem mục 8.4.

**10.3. Muốn phục vụ 10.000 kết nối thì sao?**
Mô hình mỗi kết nối một luồng tốn khoảng 1 MB bộ nhớ ngăn xếp cho mỗi luồng. Có hai hướng:
- **NIO**: dùng `Selector`, một vài luồng quản lý nhiều kênh không chặn (non-blocking).
- **Luồng ảo** (Java 21): giữ nguyên kiểu code chặn như hiện tại nhưng luồng rất nhẹ, chỉ cần thay `newFixedThreadPool` bằng `newVirtualThreadPerTaskExecutor()`.

---

## 11. Kịch bản demo 7 phút

1. **(30 giây) Mở server.** Chỉ vào thông tin trên giao diện: địa chỉ LAN, cổng, chế độ TLS, vân tay chứng chỉ.
2. **(1 phút) Mở client và tìm server trong LAN.** Thấy server được tìm qua UDP. Đăng nhập `SV001`, so vân tay trong hộp thoại với màn hình server.
3. **(1 phút) Nộp PDF vào BT01.** Đọc biên nhận: mã biên nhận, SHA-256 khớp. Chuyển sang server thì thấy SV001 đã chuyển sang "Đã nộp".
4. **(1 phút 30 giây) Ba trường hợp bị từ chối:**
   - nộp vào BT02 (đã hết hạn);
   - nộp tệp `.png` vào BT01 (sai định dạng);
   - đổi tên một tệp bất kỳ thành `.pdf` (sai nội dung, bị magic bytes chặn).
5. **(1 phút 30 giây) Nộp tiếp.** Đặt giới hạn 500 KB/s trên server, nộp tệp `.zip` khoảng 10 MB vào BT03. Bấm Dừng ở khoảng 40%, rồi nộp lại: thấy "nộp tiếp từ 4 MB".
6. **(1 phút) Wireshark** (nếu được phép cài):
   - chạy `--no-tls` để thấy mật khẩu dạng bản rõ;
   - chạy lại với TLS để thấy dữ liệu đã mã hóa.
7. **(30 giây) Xuất CSV** tình hình nộp bài và mở bằng Excel.

**Chuẩn bị trước buổi bảo vệ:**
- Một tệp PDF nhỏ.
- Một tệp `.png`.
- Một tệp không phải PDF đã đổi đuôi thành `.pdf`.
- Một tệp `.zip` khoảng 10 MB.
- Xóa thư mục `submissions/` để bảng tình hình nộp bài bắt đầu trống.
- Mở sẵn cổng tường lửa TCP 6789 và UDP 5001.
