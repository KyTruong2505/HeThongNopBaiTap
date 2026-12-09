package client;

/** Server từ chối yêu cầu (sai mật khẩu, quá hạn, sai định dạng...). Kết nối vẫn dùng được. */
public class ServerException extends Exception {
    public ServerException(String message) {
        super(message);
    }
}
