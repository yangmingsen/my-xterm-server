package top.yms.xterm;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * my-xterm-server 启动类
 */
@SpringBootApplication
@MapperScan("top.yms.xterm.mapper")
@EnableAsync
@EnableScheduling
public class MyXtermApplication {

    public static void main(String[] args) {
        SpringApplication.run(MyXtermApplication.class, args);
    }
}
