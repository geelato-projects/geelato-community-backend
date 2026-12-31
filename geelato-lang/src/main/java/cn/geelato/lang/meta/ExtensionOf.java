package cn.geelato.lang.meta;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * 声明本实体为指定实体（主实体）的扩展模型：1:1 关联另一张表，主实体零配置，
 * 读写主实体时自动合并本实体的字段（对前端无感）。
 */
@SuppressWarnings("ALL")
@Target(TYPE)
@Retention(RUNTIME)
@Documented
public @interface ExtensionOf {

    /**
     * @return 主实体类（优先）.
     */
    Class<?> value() default void.class;

    /**
     * @return 主实体名（主实体为 DB 源实体等无 Class 场景）.
     */
    String entityName() default "";

    /**
     * @return 本实体（扩展表）侧的关联列，默认 "id" 即共享主键（ext.id = main.id）.
     */
    String joinColumn() default "id";
}
