package cn.community.carbon.proof;

import java.io.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

public record ClaimImage(String mediaType, byte[] content) {
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final long MAX_PIXELS = 12_000_000;
    public static ClaimImage read(MultipartFile file) {
        if (file.isEmpty()) throw new ResponseStatusException(BAD_REQUEST,"请选择凭证图片");
        if (file.getSize()>MAX_BYTES) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        try {
            byte[] bytes=file.getBytes();
            try(var input=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers=ImageIO.getImageReaders(input);
                if(!readers.hasNext()) throw invalid();
                var reader=readers.next();
                try {
                    String format=reader.getFormatName().toLowerCase(Locale.ROOT);
                    if(!Set.of("jpeg","png").contains(format)) throw invalid();
                    reader.setInput(input,true,true);
                    int width=reader.getWidth(0),height=reader.getHeight(0);
                    if((long)width*height>MAX_PIXELS || width>8192 || height>8192)
                        throw new ResponseStatusException(PAYLOAD_TOO_LARGE,"图片像素过大");
                    reader.addIIOReadWarningListener((source,message)->{ throw invalid(); });
                    reader.read(0);
                    return new ClaimImage("image/"+format,bytes);
                } finally { reader.dispose(); }
            }
        } catch(IOException | IllegalArgumentException e) { throw invalid(); }
    }
    private static ResponseStatusException invalid() { return new ResponseStatusException(BAD_REQUEST,"请上传完整的 PNG 或 JPEG 图片"); }
}
