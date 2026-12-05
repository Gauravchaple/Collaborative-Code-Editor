/**
 * Multi-Language Boilerplate Templates for CodeCollab
 */

export function sanitizeJavaClassName(fileName) {
  if (!fileName) return 'Main';
  const cleanName = fileName.includes('/') ? fileName.substring(fileName.lastIndexOf('/') + 1) : fileName;
  const baseName = cleanName.endsWith('.java') ? cleanName.substring(0, cleanName.length() - 5) : cleanName;
  const sanitized = baseName.replace(/[^a-zA-Z0-9_]/g, '');
  if (!sanitized || /^[0-9]/.test(sanitized)) {
    return 'Main';
  }
  return sanitized.charAt(0).toUpperCase() + sanitized.slice(1);
}

export function sanitizeComponentName(fileName) {
  if (!fileName) return 'Component';
  const cleanName = fileName.includes('/') ? fileName.substring(fileName.lastIndexOf('/') + 1) : fileName;
  const dotIdx = cleanName.indexOf('.');
  const baseName = dotIdx > 0 ? cleanName.substring(0, dotIdx) : cleanName;
  const sanitized = baseName.replace(/[^a-zA-Z0-9_]/g, '');
  if (!sanitized || /^[0-9]/.test(sanitized)) {
    return 'Component';
  }
  return sanitized.charAt(0).toUpperCase() + sanitized.slice(1);
}

export function getBoilerplate(fileName = '', language = '') {
  const cleanName = fileName.includes('/') ? fileName.substring(fileName.lastIndexOf('/') + 1) : fileName;
  const ext = cleanName.includes('.') ? cleanName.split('.').pop().toLowerCase() : '';
  const lang = (language || ext || '').toLowerCase();

  // Java
  if (lang === 'java' || ext === 'java') {
    const className = sanitizeJavaClassName(cleanName);
    return `public class ${className} {
    public static void main(String[] args) {
        System.out.println("Hello, World!");
    }
}
`;
  }

  // Python
  if (lang === 'python' || lang === 'py' || ext === 'py') {
    return `def main():
    print("Hello, World!")

if __name__ == "__main__":
    main()
`;
  }

  // C++
  if (lang === 'cpp' || lang === 'c++' || ext === 'cpp' || ext === 'cc' || ext === 'cxx' || ext === 'hpp') {
    return `#include <iostream>
using namespace std;

int main() {
    cout << "Hello, World!" << endl;
    return 0;
}
`;
  }

  // C
  if (lang === 'c' || ext === 'c' || ext === 'h') {
    return `#include <stdio.h>

int main() {
    printf("Hello, World!\\n");
    return 0;
}
`;
  }

  // React JSX
  if (ext === 'jsx' || lang === 'jsx') {
    const componentName = sanitizeComponentName(cleanName);
    return `import React from 'react';

export default function ${componentName}() {
  return (
    <div>
      <h1>Hello from ${componentName}</h1>
    </div>
  );
}
`;
  }

  // React TypeScript TSX
  if (ext === 'tsx' || lang === 'tsx') {
    const componentName = sanitizeComponentName(cleanName);
    return `import React from 'react';

interface ${componentName}Props {
  title?: string;
}

export const ${componentName}: React.FC<${componentName}Props> = ({ title = 'Hello from ${componentName}' }) => {
  return (
    <div>
      <h1>{title}</h1>
    </div>
  );
};

export default ${componentName};
`;
  }

  // JavaScript
  if (lang === 'javascript' || lang === 'js' || ext === 'js' || ext === 'mjs' || ext === 'cjs') {
    return `function main() {
    console.log("Hello, World!");
}

main();
`;
  }

  // TypeScript
  if (lang === 'typescript' || lang === 'ts' || ext === 'ts') {
    return `function greet(name: string): string {
    return \`Hello, \${name}!\`;
}

console.log(greet("World"));
`;
  }

  // C#
  if (lang === 'csharp' || lang === 'cs' || ext === 'cs') {
    const className = sanitizeJavaClassName(cleanName);
    return `using System;

namespace CodeCollabApp
{
    class ${className}
    {
        static void Main(string[] args)
        {
            Console.WriteLine("Hello, World!");
        }
    }
}
`;
  }

  // Go
  if (lang === 'go' || ext === 'go') {
    return `package main

import "fmt"

func main() {
    fmt.Println("Hello, World!")
}
`;
  }

  // Rust
  if (lang === 'rust' || lang === 'rs' || ext === 'rs') {
    return `fn main() {
    println!("Hello, World!");
}
`;
  }

  // PHP
  if (lang === 'php' || ext === 'php') {
    return `<?php

echo "Hello, World!\\n";
`;
  }

  // Ruby
  if (lang === 'ruby' || lang === 'rb' || ext === 'rb') {
    return `def main
  puts "Hello, World!"
end

main
`;
  }

  // HTML
  if (lang === 'html' || ext === 'html' || ext === 'htm') {
    return `<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>CodeCollab App</title>
</head>
<body>
    <h1>Hello, World!</h1>
</body>
</html>
`;
  }

  // CSS / SCSS
  if (lang === 'css' || ext === 'css') {
    return `/* Stylesheet */
* {
    box-sizing: border-box;
    margin: 0;
    padding: 0;
}

body {
    font-family: system-ui, -apple-system, sans-serif;
}
`;
  }

  if (lang === 'scss' || ext === 'scss' || ext === 'sass') {
    return `/* SCSS Stylesheet */
$primary-color: #8B5CF6;

body {
    color: $primary-color;
}
`;
  }

  // JSON
  if (lang === 'json' || ext === 'json') {
    return `{
}
`;
  }

  // XML
  if (lang === 'xml' || ext === 'xml') {
    return `<?xml version="1.0" encoding="UTF-8"?>
<root>
</root>
`;
  }

  // YAML
  if (lang === 'yaml' || lang === 'yml' || ext === 'yaml' || ext === 'yml') {
    return `# Configuration
version: "1.0"
`;
  }

  // TOML
  if (lang === 'toml' || ext === 'toml') {
    return `[package]
name = "codecollab-project"
version = "1.0.0"
`;
  }

  // SQL
  if (lang === 'sql' || ext === 'sql') {
    return `-- SQL Script
SELECT 'Hello, World!' AS message;
`;
  }

  // Markdown
  if (lang === 'markdown' || lang === 'md' || ext === 'md') {
    const baseName = cleanName.includes('.') ? cleanName.substring(0, cleanName.lastIndexOf('.')) : cleanName;
    return `# ${baseName || 'Project Documentation'}

Welcome to CodeCollab!
`;
  }

  return '';
}

export function detectLanguageFromFilename(fileName = '') {
  const cleanName = fileName.includes('/') ? fileName.substring(fileName.lastIndexOf('/') + 1) : fileName;
  const ext = cleanName.includes('.') ? cleanName.split('.').pop().toLowerCase() : '';
  switch (ext) {
    case 'java':
      return 'java';
    case 'py':
      return 'python';
    case 'cpp':
    case 'cc':
    case 'cxx':
    case 'hpp':
      return 'cpp';
    case 'c':
    case 'h':
      return 'c';
    case 'cs':
      return 'csharp';
    case 'go':
      return 'go';
    case 'rs':
      return 'rust';
    case 'php':
      return 'php';
    case 'rb':
      return 'ruby';
    case 'js':
    case 'mjs':
    case 'cjs':
      return 'javascript';
    case 'ts':
      return 'typescript';
    case 'jsx':
      return 'jsx';
    case 'tsx':
      return 'tsx';
    case 'html':
    case 'htm':
      return 'html';
    case 'css':
      return 'css';
    case 'scss':
    case 'sass':
      return 'scss';
    case 'json':
      return 'json';
    case 'xml':
      return 'xml';
    case 'yaml':
    case 'yml':
      return 'yaml';
    case 'toml':
      return 'toml';
    case 'sql':
      return 'sql';
    case 'md':
    case 'markdown':
      return 'markdown';
    default:
      return 'plaintext';
  }
}
