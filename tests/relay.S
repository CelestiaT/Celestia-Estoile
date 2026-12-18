// The guest preload must reach ARM64 glibc without being loaded by an x86-64 shell.
// Replace relay argv[0] with QEMU and the APK's loader, keeping the guest env intact.
.section .rodata
qemu: .asciz QEMU_PATH
loader: .asciz LOADER_PATH
.text
.global _start
_start:
    mov (%rsp), %rax
    lea 16(%rsp,%rax,8), %rdx
    lea qemu(%rip), %rdi
    mov %rdi, (%rsp)
    lea loader(%rip), %rax
    mov %rax, 8(%rsp)
    mov %rsp, %rsi
    mov $59, %eax
    syscall
    mov $127, %edi
    mov $60, %eax
    syscall
.section .note.GNU-stack,"",@progbits
