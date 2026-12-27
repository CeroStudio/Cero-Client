//! Draws a scene with the graphics card, in memory: the picture is then a part of the interface like any other.
//!
//! The library of the system is loaded while running. Each picture is finished before the function returns,
//! so nothing is in use between two of them.

use crate::image::resize;
use crate::scene::{Mesh, Shot, Texture, Vertex};
use ash::{vk, Device, Entry, Instance};
use glam::{Mat4, Vec3};
use std::collections::HashMap;
use std::ffi::{c_char, CStr};
use std::rc::{Rc, Weak};
use tiny_skia::{Pixmap, PremultipliedColorU8};

/// The memory of a picture has the same order as tiny-skia.
const COLOR: vk::Format = vk::Format::R8G8B8A8_UNORM;
const DEPTH: vk::Format = vk::Format::D32_SFLOAT;
/// Every graphics card can do it.
const SAMPLES: vk::SampleCountFlags = vk::SampleCountFlags::TYPE_4;
const TIMEOUT: u64 = 5_000_000_000;
const STAGES: vk::ShaderStageFlags = vk::ShaderStageFlags::from_raw(vk::ShaderStageFlags::VERTEX.as_raw() | vk::ShaderStageFlags::FRAGMENT.as_raw());
const WHOLE: vk::ImageSubresourceRange = vk::ImageSubresourceRange {
    aspect_mask: vk::ImageAspectFlags::COLOR,
    base_mip_level: 0,
    level_count: vk::REMAINING_MIP_LEVELS,
    base_array_layer: 0,
    layer_count: 1,
};

/// The same as in the shaders. Its 128 bytes are the most that every graphics card accepts.
#[repr(C)]
struct Push {
    place: Mat4,
    turn: [[f32; 4]; 3],
    color: [f32; 4],
}

#[derive(Default)]
struct Buffer {
    buffer: vk::Buffer,
    memory: vk::DeviceMemory,
    /// Always visible by the processor.
    data: usize,
    size: usize,
}

#[derive(Default)]
struct Image {
    image: vk::Image,
    memory: vk::DeviceMemory,
    view: vk::ImageView,
}

struct Shown {
    image: Image,
    descriptors: vk::DescriptorPool,
    /// Smooth, then pixelated.
    sets: Vec<vk::DescriptorSet>,
}

/// Where a size of picture is drawn.
#[derive(Default)]
struct Target {
    width: u32,
    height: u32,
    /// Several samples per pixel, their depth, then the result.
    images: Vec<Image>,
    framebuffer: vk::Framebuffer,
    result: Buffer,
}

pub struct Vulkan {
    pub name: String,
    device: Device,
    queue: vk::Queue,
    memories: vk::PhysicalDeviceMemoryProperties,
    commands: vk::CommandPool,
    command: vk::CommandBuffer,
    fence: vk::Fence,
    pass: vk::RenderPass,
    set_layout: vk::DescriptorSetLayout,
    layout: vk::PipelineLayout,
    /// For what hides the rest, then for what is transparent.
    pipelines: Vec<vk::Pipeline>,
    samplers: Vec<vk::Sampler>,
    target: Target,
    meshes: HashMap<*const Mesh, (Weak<Mesh>, Buffer)>,
    textures: HashMap<*const Texture, (Weak<Texture>, Shown)>,
    /// For the objects without texture.
    white: Rc<Texture>,
    instance: Opened,
}

/// Closed last.
struct Opened {
    instance: Instance,
    _entry: Entry,
}

impl Drop for Opened {
    fn drop(&mut self) {
        unsafe { self.instance.destroy_instance(None) }
    }
}

fn error(what: vk::Result) -> String {
    format!("Vulkan: {what:?}")
}

fn load() -> Result<Entry, String> {
    let first = match unsafe { Entry::load() } {
        Ok(entry) => return Ok(entry),
        Err(error) => error.to_string(),
    };
    // macOS has no Vulkan: MoltenVK translates it, when it is there.
    #[cfg(target_os = "macos")]
    for name in ["libvulkan.1.dylib", "libMoltenVK.dylib"] {
        if let Ok(entry) = unsafe { Entry::load_from(name) } {
            return Ok(entry);
        }
    }
    Err(first)
}

fn words(shader: &[u8]) -> Vec<u32> {
    shader.chunks_exact(4).map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]])).collect()
}

fn bytes<T>(list: &[T]) -> &[u8] {
    // Only for types without any hole.
    unsafe { std::slice::from_raw_parts(list.as_ptr().cast(), std::mem::size_of_val(list)) }
}

impl Vulkan {
    pub fn new() -> Result<Vulkan, String> {
        unsafe {
            let entry = load()?;
            let has = |list: &[vk::ExtensionProperties], name: &CStr| list.iter().any(|e| e.extension_name_as_c_str() == Ok(name));
            let app = vk::ApplicationInfo::default().api_version(vk::API_VERSION_1_0);
            let extensions = entry.enumerate_instance_extension_properties(None).map_err(error)?;
            let mut names: Vec<*const c_char> = vec![];
            let mut flags = vk::InstanceCreateFlags::empty();
            if has(&extensions, ash::khr::portability_enumeration::NAME) {
                names.push(ash::khr::portability_enumeration::NAME.as_ptr());
                flags = vk::InstanceCreateFlags::ENUMERATE_PORTABILITY_KHR;
                if has(&extensions, ash::khr::get_physical_device_properties2::NAME) {
                    names.push(ash::khr::get_physical_device_properties2::NAME.as_ptr());
                }
            }
            let info = vk::InstanceCreateInfo::default().application_info(&app).enabled_extension_names(&names).flags(flags);
            let instance = entry.create_instance(&info, None).map_err(error)?;
            let opened = Opened { instance, _entry: entry };
            let instance = &opened.instance;

            // The card of the processor first: the other one is for the game, and uses more power.
            let mut found = vec![];
            for card in instance.enumerate_physical_devices().map_err(error)? {
                let properties = instance.get_physical_device_properties(card);
                let rank = match properties.device_type {
                    vk::PhysicalDeviceType::INTEGRATED_GPU => 0,
                    vk::PhysicalDeviceType::DISCRETE_GPU => 1,
                    vk::PhysicalDeviceType::VIRTUAL_GPU => 2,
                    // Vulkan imitated by the processor: Husk does it for less.
                    _ => continue,
                };
                let family = instance.get_physical_device_queue_family_properties(card).iter().position(|f| f.queue_flags.contains(vk::QueueFlags::GRAPHICS));
                let depth = instance.get_physical_device_format_properties(card, DEPTH).optimal_tiling_features;
                if let (Some(family), true) = (family, depth.contains(vk::FormatFeatureFlags::DEPTH_STENCIL_ATTACHMENT)) {
                    found.push((rank, card, family as u32, properties));
                }
            }
            let (_, card, family, properties) = found.into_iter().min_by_key(|(rank, ..)| *rank).ok_or("no graphics card")?;

            let extensions = instance.enumerate_device_extension_properties(card).map_err(error)?;
            // Must be asked for where it exists.
            let portability = has(&extensions, ash::khr::portability_subset::NAME).then_some(ash::khr::portability_subset::NAME.as_ptr());
            let queues = [vk::DeviceQueueCreateInfo::default().queue_family_index(family).queue_priorities(&[1.0])];
            let info = vk::DeviceCreateInfo::default().queue_create_infos(&queues).enabled_extension_names(portability.as_slice());
            let device = instance.create_device(card, &info, None).map_err(error)?;
            let mut white = Pixmap::new(1, 1).ok_or("no memory")?;
            white.fill(tiny_skia::Color::WHITE);
            // From here, everything is closed with it if something fails.
            let mut vulkan = Vulkan {
                name: properties.device_name_as_c_str().unwrap_or(c"?").to_string_lossy().into_owned(),
                queue: device.get_device_queue(family, 0),
                memories: instance.get_physical_device_memory_properties(card),
                device,
                commands: vk::CommandPool::null(),
                command: vk::CommandBuffer::null(),
                fence: vk::Fence::null(),
                pass: vk::RenderPass::null(),
                set_layout: vk::DescriptorSetLayout::null(),
                layout: vk::PipelineLayout::null(),
                pipelines: vec![],
                samplers: vec![],
                target: Target::default(),
                meshes: HashMap::new(),
                textures: HashMap::new(),
                white: Rc::new(Texture::new(Rc::new(white))),
                instance: opened,
            };
            vulkan.prepare(family).map_err(error)?;
            Ok(vulkan)
        }
    }

    unsafe fn prepare(&mut self, family: u32) -> Result<(), vk::Result> {
        let device = &self.device;
        let info = vk::CommandPoolCreateInfo::default().queue_family_index(family).flags(vk::CommandPoolCreateFlags::RESET_COMMAND_BUFFER);
        self.commands = device.create_command_pool(&info, None)?;
        self.command = device.allocate_command_buffers(&vk::CommandBufferAllocateInfo::default().command_pool(self.commands).command_buffer_count(1))?[0];
        self.fence = device.create_fence(&vk::FenceCreateInfo::default(), None)?;
        // The faces of a skin are side by side: too small, they would mix.
        for (filter, smallest) in [(vk::Filter::LINEAR, vk::LOD_CLAMP_NONE), (vk::Filter::NEAREST, 2.0)] {
            let info = vk::SamplerCreateInfo::default().mag_filter(filter).min_filter(vk::Filter::LINEAR).mipmap_mode(vk::SamplerMipmapMode::LINEAR).max_lod(smallest);
            self.samplers.push(device.create_sampler(&info, None)?);
        }

        let attachment = |format, samples, store, last| {
            vk::AttachmentDescription::default().format(format).samples(samples).load_op(vk::AttachmentLoadOp::CLEAR).store_op(store)
                .stencil_load_op(vk::AttachmentLoadOp::DONT_CARE).stencil_store_op(vk::AttachmentStoreOp::DONT_CARE).final_layout(last)
        };
        let attachments = [
            attachment(COLOR, SAMPLES, vk::AttachmentStoreOp::DONT_CARE, vk::ImageLayout::COLOR_ATTACHMENT_OPTIMAL),
            attachment(DEPTH, SAMPLES, vk::AttachmentStoreOp::DONT_CARE, vk::ImageLayout::DEPTH_STENCIL_ATTACHMENT_OPTIMAL),
            attachment(COLOR, vk::SampleCountFlags::TYPE_1, vk::AttachmentStoreOp::STORE, vk::ImageLayout::TRANSFER_SRC_OPTIMAL).load_op(vk::AttachmentLoadOp::DONT_CARE),
        ];
        let place = |attachment, layout| vk::AttachmentReference { attachment, layout };
        let (colors, resolved) = ([place(0, vk::ImageLayout::COLOR_ATTACHMENT_OPTIMAL)], [place(2, vk::ImageLayout::COLOR_ATTACHMENT_OPTIMAL)]);
        let depth = place(1, vk::ImageLayout::DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
        let subpasses = [vk::SubpassDescription::default().color_attachments(&colors).resolve_attachments(&resolved).depth_stencil_attachment(&depth)];
        // The picture is copied once it is drawn.
        let dependencies = [vk::SubpassDependency::default().src_subpass(0).dst_subpass(vk::SUBPASS_EXTERNAL)
            .src_stage_mask(vk::PipelineStageFlags::COLOR_ATTACHMENT_OUTPUT).src_access_mask(vk::AccessFlags::COLOR_ATTACHMENT_WRITE)
            .dst_stage_mask(vk::PipelineStageFlags::TRANSFER).dst_access_mask(vk::AccessFlags::TRANSFER_READ)];
        let info = vk::RenderPassCreateInfo::default().attachments(&attachments).subpasses(&subpasses).dependencies(&dependencies);
        self.pass = device.create_render_pass(&info, None)?;

        let bindings = [vk::DescriptorSetLayoutBinding::default().descriptor_type(vk::DescriptorType::COMBINED_IMAGE_SAMPLER).descriptor_count(1).stage_flags(vk::ShaderStageFlags::FRAGMENT)];
        self.set_layout = device.create_descriptor_set_layout(&vk::DescriptorSetLayoutCreateInfo::default().bindings(&bindings), None)?;
        let (sets, pushes) = ([self.set_layout], [vk::PushConstantRange { stage_flags: STAGES, offset: 0, size: size_of::<Push>() as u32 }]);
        self.layout = device.create_pipeline_layout(&vk::PipelineLayoutCreateInfo::default().set_layouts(&sets).push_constant_ranges(&pushes), None)?;

        let module = |code: &[u8]| device.create_shader_module(&vk::ShaderModuleCreateInfo::default().code(&words(code)), None);
        let vertex = module(include_bytes!("shaders/scene.vert.spv"))?;
        let fragment = match module(include_bytes!("shaders/scene.frag.spv")) {
            Ok(module) => module,
            Err(error) => {
                device.destroy_shader_module(vertex, None);
                return Err(error);
            }
        };
        let pipelines = self.pipelines(vertex, fragment);
        device.destroy_shader_module(vertex, None);
        device.destroy_shader_module(fragment, None);
        self.pipelines = pipelines?;
        Ok(())
    }

    unsafe fn pipelines(&self, vertex: vk::ShaderModule, fragment: vk::ShaderModule) -> Result<Vec<vk::Pipeline>, vk::Result> {
        let stage = |stage, module| vk::PipelineShaderStageCreateInfo::default().stage(stage).module(module).name(c"main");
        // The constant "hides" of the shader.
        let constant = [vk::SpecializationMapEntry { constant_id: 0, offset: 0, size: 4 }];
        let values = [1u32, 0].map(u32::to_ne_bytes);
        let constants = [0, 1].map(|i| vk::SpecializationInfo::default().map_entries(&constant).data(&values[i]));
        let stages = [0, 1].map(|i| {
            [stage(vk::ShaderStageFlags::VERTEX, vertex), stage(vk::ShaderStageFlags::FRAGMENT, fragment).specialization_info(&constants[i])]
        });
        let bindings = [vk::VertexInputBindingDescription { binding: 0, stride: size_of::<Vertex>() as u32, input_rate: vk::VertexInputRate::VERTEX }];
        let field = |location, format, offset| vk::VertexInputAttributeDescription { location, binding: 0, format, offset: offset as u32 };
        let fields = [
            field(0, vk::Format::R32G32B32_SFLOAT, std::mem::offset_of!(Vertex, position)),
            field(1, vk::Format::R32G32B32_SFLOAT, std::mem::offset_of!(Vertex, normal)),
            field(2, vk::Format::R32G32_SFLOAT, std::mem::offset_of!(Vertex, uv)),
            field(3, vk::Format::R32_SFLOAT, std::mem::offset_of!(Vertex, shade)),
        ];
        let input = vk::PipelineVertexInputStateCreateInfo::default().vertex_binding_descriptions(&bindings).vertex_attribute_descriptions(&fields);
        let assembly = vk::PipelineInputAssemblyStateCreateInfo::default().topology(vk::PrimitiveTopology::TRIANGLE_LIST);
        let viewport = vk::PipelineViewportStateCreateInfo::default().viewport_count(1).scissor_count(1);
        let raster = vk::PipelineRasterizationStateCreateInfo::default().polygon_mode(vk::PolygonMode::FILL)
            .cull_mode(vk::CullModeFlags::NONE).front_face(vk::FrontFace::COUNTER_CLOCKWISE).line_width(1.0);
        let samples = vk::PipelineMultisampleStateCreateInfo::default().rasterization_samples(SAMPLES);
        let (one, rest) = (vk::BlendFactor::ONE, vk::BlendFactor::ONE_MINUS_SRC_ALPHA);
        let blend = [vk::PipelineColorBlendAttachmentState::default().blend_enable(true).color_write_mask(vk::ColorComponentFlags::RGBA)
            .src_color_blend_factor(one).dst_color_blend_factor(rest).src_alpha_blend_factor(one).dst_alpha_blend_factor(rest)];
        let blend = vk::PipelineColorBlendStateCreateInfo::default().attachments(&blend);
        let dynamic = vk::PipelineDynamicStateCreateInfo::default().dynamic_states(&[vk::DynamicState::VIEWPORT, vk::DynamicState::SCISSOR]);
        let depths = [true, false].map(|hides| {
            vk::PipelineDepthStencilStateCreateInfo::default().depth_test_enable(true).depth_write_enable(hides).depth_compare_op(vk::CompareOp::GREATER_OR_EQUAL)
        });
        let infos = [0, 1].map(|i| {
            vk::GraphicsPipelineCreateInfo::default().stages(&stages[i]).vertex_input_state(&input).input_assembly_state(&assembly).viewport_state(&viewport)
                .rasterization_state(&raster).multisample_state(&samples).depth_stencil_state(&depths[i]).color_blend_state(&blend).dynamic_state(&dynamic)
                .layout(self.layout).render_pass(self.pass)
        });
        self.device.create_graphics_pipelines(vk::PipelineCache::null(), &infos, None).map_err(|(made, error)| {
            made.into_iter().for_each(|pipeline| self.device.destroy_pipeline(pipeline, None));
            error
        })
    }

    // --- Memory ---

    unsafe fn allocate(&self, needs: vk::MemoryRequirements, choices: &[vk::MemoryPropertyFlags]) -> Result<vk::DeviceMemory, vk::Result> {
        let kinds = &self.memories.memory_types[..self.memories.memory_type_count as usize];
        let mut result = Err(vk::Result::ERROR_OUT_OF_DEVICE_MEMORY);
        for wanted in choices {
            let kind = kinds.iter().enumerate().position(|(i, kind)| needs.memory_type_bits & 1 << i != 0 && kind.property_flags.contains(*wanted));
            if let Some(kind) = kind {
                result = self.device.allocate_memory(&vk::MemoryAllocateInfo::default().allocation_size(needs.size).memory_type_index(kind as u32), None);
                if result.is_ok() {
                    break;
                }
            }
        }
        result
    }

    /// `best` is the memory to prefer, among those that the processor sees.
    unsafe fn buffer(&self, size: usize, usage: vk::BufferUsageFlags, best: vk::MemoryPropertyFlags) -> Result<Buffer, vk::Result> {
        let info = vk::BufferCreateInfo::default().size(size.max(1) as u64).usage(usage);
        let mut made = Buffer { buffer: self.device.create_buffer(&info, None)?, size, ..Buffer::default() };
        let visible = vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT;
        let filled = (|| {
            made.memory = self.allocate(self.device.get_buffer_memory_requirements(made.buffer), &[visible | best, visible])?;
            self.device.bind_buffer_memory(made.buffer, made.memory, 0)?;
            made.data = self.device.map_memory(made.memory, 0, vk::WHOLE_SIZE, vk::MemoryMapFlags::empty())? as usize;
            Ok(())
        })();
        if let Err(error) = filled {
            self.free_buffer(&made);
            return Err(error);
        }
        Ok(made)
    }

    unsafe fn write(&self, buffer: &Buffer, offset: usize, data: &[u8]) {
        assert!(offset + data.len() <= buffer.size);
        std::ptr::copy_nonoverlapping(data.as_ptr(), (buffer.data as *mut u8).add(offset), data.len());
    }

    unsafe fn image(&self, width: u32, height: u32, levels: u32, format: vk::Format, samples: vk::SampleCountFlags, usage: vk::ImageUsageFlags) -> Result<Image, vk::Result> {
        let info = vk::ImageCreateInfo::default().image_type(vk::ImageType::TYPE_2D).format(format).extent(vk::Extent3D { width, height, depth: 1 })
            .mip_levels(levels).array_layers(1).samples(samples).usage(usage);
        let mut made = Image { image: self.device.create_image(&info, None)?, ..Image::default() };
        let aspect_mask = if format == DEPTH { vk::ImageAspectFlags::DEPTH } else { vk::ImageAspectFlags::COLOR };
        let filled = (|| {
            made.memory = self.allocate(self.device.get_image_memory_requirements(made.image), &[vk::MemoryPropertyFlags::DEVICE_LOCAL, vk::MemoryPropertyFlags::empty()])?;
            self.device.bind_image_memory(made.image, made.memory, 0)?;
            let info = vk::ImageViewCreateInfo::default().image(made.image).view_type(vk::ImageViewType::TYPE_2D).format(format)
                .subresource_range(vk::ImageSubresourceRange { aspect_mask, ..WHOLE });
            made.view = self.device.create_image_view(&info, None)?;
            Ok(())
        })();
        if let Err(error) = filled {
            self.free_image(&made);
            return Err(error);
        }
        Ok(made)
    }

    unsafe fn free_buffer(&self, buffer: &Buffer) {
        self.device.destroy_buffer(buffer.buffer, None);
        self.device.free_memory(buffer.memory, None);
    }

    unsafe fn free_image(&self, image: &Image) {
        self.device.destroy_image_view(image.view, None);
        self.device.destroy_image(image.image, None);
        self.device.free_memory(image.memory, None);
    }

    unsafe fn free_target(&self, target: &Target) {
        self.device.destroy_framebuffer(target.framebuffer, None);
        target.images.iter().for_each(|image| self.free_image(image));
        self.free_buffer(&target.result);
    }

    unsafe fn free_shown(&self, shown: &Shown) {
        self.device.destroy_descriptor_pool(shown.descriptors, None);
        self.free_image(&shown.image);
    }

    /// Runs the commands, and waits for their end.
    unsafe fn run(&self, record: impl FnOnce(vk::CommandBuffer)) -> Result<(), vk::Result> {
        let (device, commands) = (&self.device, [self.command]);
        device.begin_command_buffer(self.command, &vk::CommandBufferBeginInfo::default().flags(vk::CommandBufferUsageFlags::ONE_TIME_SUBMIT))?;
        record(self.command);
        device.end_command_buffer(self.command)?;
        device.queue_submit(self.queue, &[vk::SubmitInfo::default().command_buffers(&commands)], self.fence)?;
        device.wait_for_fences(&[self.fence], true, TIMEOUT)?;
        device.reset_fences(&[self.fence])
    }

    // --- What the scenes use ---

    unsafe fn send_mesh(&mut self, mesh: &Rc<Mesh>) -> Result<(), vk::Result> {
        if self.meshes.contains_key(&Rc::as_ptr(mesh)) {
            return Ok(());
        }
        let (vertices, indices) = (bytes(&mesh.vertices), bytes(&mesh.indices));
        let usage = vk::BufferUsageFlags::VERTEX_BUFFER | vk::BufferUsageFlags::INDEX_BUFFER;
        let buffer = self.buffer(vertices.len() + indices.len(), usage, vk::MemoryPropertyFlags::DEVICE_LOCAL)?;
        self.write(&buffer, 0, vertices);
        self.write(&buffer, vertices.len(), indices);
        self.meshes.insert(Rc::as_ptr(mesh), (Rc::downgrade(mesh), buffer));
        Ok(())
    }

    unsafe fn send_texture(&mut self, texture: &Rc<Texture>) -> Result<(), vk::Result> {
        if self.textures.contains_key(&Rc::as_ptr(texture)) {
            return Ok(());
        }
        // Smaller and smaller, to stay smooth from far away.
        let mut levels = vec![(*texture.pixels).clone()];
        while let Some(half) = levels.last().filter(|last| last.width().max(last.height()) > 1) {
            let Some(half) = resize(half, (half.width() / 2).max(1), (half.height() / 2).max(1), false) else { break };
            levels.push(half);
        }
        let staging = self.buffer(levels.iter().map(|level| level.data().len()).sum(), vk::BufferUsageFlags::TRANSFER_SRC, vk::MemoryPropertyFlags::empty())?;
        let mut copies = vec![];
        let mut offset = 0;
        for (level, pixels) in levels.iter().enumerate() {
            self.write(&staging, offset, pixels.data());
            copies.push(vk::BufferImageCopy::default().buffer_offset(offset as u64)
                .image_subresource(vk::ImageSubresourceLayers { mip_level: level as u32, ..first_level() })
                .image_extent(vk::Extent3D { width: pixels.width(), height: pixels.height(), depth: 1 }));
            offset += pixels.data().len();
        }
        let result = self.show_texture(texture, &staging, &copies);
        self.free_buffer(&staging);
        self.textures.insert(Rc::as_ptr(texture), (Rc::downgrade(texture), result?));
        Ok(())
    }

    unsafe fn show_texture(&self, texture: &Texture, staging: &Buffer, copies: &[vk::BufferImageCopy]) -> Result<Shown, vk::Result> {
        let usage = vk::ImageUsageFlags::SAMPLED | vk::ImageUsageFlags::TRANSFER_DST;
        let image = self.image(texture.pixels.width(), texture.pixels.height(), copies.len() as u32, COLOR, vk::SampleCountFlags::TYPE_1, usage)?;
        let mut shown = Shown { image, descriptors: vk::DescriptorPool::null(), sets: vec![] };
        let device = &self.device;
        let filled = (|| {
            self.run(|command| {
                let change = |from, to, before, after| {
                    vk::ImageMemoryBarrier::default().image(shown.image.image).subresource_range(WHOLE).old_layout(from).new_layout(to)
                        .src_access_mask(before).dst_access_mask(after)
                        .src_queue_family_index(vk::QUEUE_FAMILY_IGNORED).dst_queue_family_index(vk::QUEUE_FAMILY_IGNORED)
                };
                let (copied, read) = (vk::ImageLayout::TRANSFER_DST_OPTIMAL, vk::ImageLayout::SHADER_READ_ONLY_OPTIMAL);
                let ready = change(vk::ImageLayout::UNDEFINED, copied, vk::AccessFlags::empty(), vk::AccessFlags::TRANSFER_WRITE);
                let done = change(copied, read, vk::AccessFlags::TRANSFER_WRITE, vk::AccessFlags::SHADER_READ);
                let (start, copy, draw) = (vk::PipelineStageFlags::TOP_OF_PIPE, vk::PipelineStageFlags::TRANSFER, vk::PipelineStageFlags::FRAGMENT_SHADER);
                device.cmd_pipeline_barrier(command, start, copy, vk::DependencyFlags::empty(), &[], &[], &[ready]);
                device.cmd_copy_buffer_to_image(command, staging.buffer, shown.image.image, copied, copies);
                device.cmd_pipeline_barrier(command, copy, draw, vk::DependencyFlags::empty(), &[], &[], &[done]);
            })?;
            let sizes = [vk::DescriptorPoolSize { ty: vk::DescriptorType::COMBINED_IMAGE_SAMPLER, descriptor_count: 2 }];
            shown.descriptors = device.create_descriptor_pool(&vk::DescriptorPoolCreateInfo::default().max_sets(2).pool_sizes(&sizes), None)?;
            let layouts = [self.set_layout; 2];
            shown.sets = device.allocate_descriptor_sets(&vk::DescriptorSetAllocateInfo::default().descriptor_pool(shown.descriptors).set_layouts(&layouts))?;
            for (set, sampler) in shown.sets.iter().zip(&self.samplers) {
                let info = [vk::DescriptorImageInfo { sampler: *sampler, image_view: shown.image.view, image_layout: vk::ImageLayout::SHADER_READ_ONLY_OPTIMAL }];
                let write = vk::WriteDescriptorSet::default().dst_set(*set).descriptor_type(vk::DescriptorType::COMBINED_IMAGE_SAMPLER).image_info(&info);
                device.update_descriptor_sets(&[write], &[]);
            }
            Ok(())
        })();
        if let Err(error) = filled {
            self.free_shown(&shown);
            return Err(error);
        }
        Ok(shown)
    }

    /// Forgets the meshes and the textures that no longer exist.
    unsafe fn forget(&mut self) {
        let (mut meshes, mut textures) = (std::mem::take(&mut self.meshes), std::mem::take(&mut self.textures));
        meshes.retain(|_, (mesh, buffer)| {
            let kept = mesh.strong_count() > 0;
            if !kept {
                self.free_buffer(buffer);
            }
            kept
        });
        textures.retain(|_, (texture, shown)| {
            let kept = texture.strong_count() > 0;
            if !kept {
                self.free_shown(shown);
            }
            kept
        });
        (self.meshes, self.textures) = (meshes, textures);
    }

    #[cfg(test)]
    pub fn kept(&self) -> (usize, usize) {
        (self.meshes.len(), self.textures.len())
    }

    // --- Drawing ---

    unsafe fn resize(&mut self, width: u32, height: u32) -> Result<(), vk::Result> {
        if (self.target.width, self.target.height) == (width, height) {
            return Ok(());
        }
        let old = std::mem::take(&mut self.target);
        self.free_target(&old);
        let mut target = Target::default();
        let filled = (|| {
            let color = vk::ImageUsageFlags::COLOR_ATTACHMENT;
            target.images.push(self.image(width, height, 1, COLOR, SAMPLES, color | vk::ImageUsageFlags::TRANSIENT_ATTACHMENT)?);
            target.images.push(self.image(width, height, 1, DEPTH, SAMPLES, vk::ImageUsageFlags::DEPTH_STENCIL_ATTACHMENT | vk::ImageUsageFlags::TRANSIENT_ATTACHMENT)?);
            target.images.push(self.image(width, height, 1, COLOR, vk::SampleCountFlags::TYPE_1, color | vk::ImageUsageFlags::TRANSFER_SRC)?);
            let views: Vec<_> = target.images.iter().map(|image| image.view).collect();
            let info = vk::FramebufferCreateInfo::default().render_pass(self.pass).attachments(&views).width(width).height(height).layers(1);
            target.framebuffer = self.device.create_framebuffer(&info, None)?;
            // The processor reads it: without a cache, it would be very slow.
            target.result = self.buffer(width as usize * height as usize * 4, vk::BufferUsageFlags::TRANSFER_DST, vk::MemoryPropertyFlags::HOST_CACHED)?;
            (target.width, target.height) = (width, height);
            Ok(())
        })();
        if let Err(error) = filled {
            self.free_target(&target);
            return Err(error);
        }
        self.target = target;
        Ok(())
    }

    /// The pixels stay there until the next picture.
    pub fn draw(&mut self, shot: &Shot, width: u32, height: u32) -> Result<&[PremultipliedColorU8], String> {
        unsafe {
            self.render(shot, width.max(1), height.max(1)).map_err(error)?;
            // Four bytes per pixel in both cases.
            Ok(std::slice::from_raw_parts(self.target.result.data as *const PremultipliedColorU8, self.target.result.size / 4))
        }
    }

    unsafe fn render(&mut self, shot: &Shot, width: u32, height: u32) -> Result<(), vk::Result> {
        self.forget();
        self.resize(width, height)?;
        let white = self.white.clone();
        for part in &shot.parts {
            self.send_mesh(&part.mesh)?;
            self.send_texture(part.texture.as_ref().unwrap_or(&white))?;
        }
        let (device, target) = (&self.device, &self.target);
        let area = vk::Rect2D { offset: vk::Offset2D::default(), extent: vk::Extent2D { width, height } };
        // Vulkan counts the lines from the top.
        let view = Mat4::from_scale(Vec3::new(1.0, -1.0, 1.0)) * shot.view;
        self.run(|command| {
            // Transparent, and infinitely far.
            let clear = [vk::ClearValue::default(); 3];
            let begin = vk::RenderPassBeginInfo::default().render_pass(self.pass).framebuffer(target.framebuffer).render_area(area).clear_values(&clear);
            device.cmd_begin_render_pass(command, &begin, vk::SubpassContents::INLINE);
            device.cmd_set_viewport(command, 0, &[vk::Viewport { x: 0.0, y: 0.0, width: width as f32, height: height as f32, min_depth: 0.0, max_depth: 1.0 }]);
            device.cmd_set_scissor(command, 0, &[area]);
            let mut used = vk::Pipeline::null();
            for part in &shot.parts {
                let pipeline = self.pipelines[part.see_through() as usize];
                if pipeline != used {
                    device.cmd_bind_pipeline(command, vk::PipelineBindPoint::GRAPHICS, pipeline);
                    used = pipeline;
                }
                let (_, mesh) = &self.meshes[&Rc::as_ptr(&part.mesh)];
                let (_, texture) = &self.textures[&Rc::as_ptr(part.texture.as_ref().unwrap_or(&white))];
                let (turn, light) = (part.turn(), shot.light);
                let push = Push {
                    place: view * part.transform,
                    turn: [turn.x_axis.extend(light.x), turn.y_axis.extend(light.y), turn.z_axis.extend(light.z)].map(|column| column.to_array()),
                    color: part.ink(),
                };
                device.cmd_push_constants(command, self.layout, STAGES, 0, bytes(std::slice::from_ref(&push)));
                device.cmd_bind_descriptor_sets(command, vk::PipelineBindPoint::GRAPHICS, self.layout, 0, &[texture.sets[part.pixelated as usize]], &[]);
                device.cmd_bind_vertex_buffers(command, 0, &[mesh.buffer], &[0]);
                device.cmd_bind_index_buffer(command, mesh.buffer, size_of_val(&part.mesh.vertices[..]) as u64, vk::IndexType::UINT32);
                device.cmd_draw_indexed(command, part.mesh.indices.len() as u32, 1, 0, 0, 0);
            }
            device.cmd_end_render_pass(command);
            let copy = vk::BufferImageCopy::default().image_subresource(first_level()).image_extent(vk::Extent3D { width, height, depth: 1 });
            device.cmd_copy_image_to_buffer(command, target.images[2].image, vk::ImageLayout::TRANSFER_SRC_OPTIMAL, target.result.buffer, &[copy]);
            let read = vk::BufferMemoryBarrier::default().buffer(target.result.buffer).size(vk::WHOLE_SIZE)
                .src_access_mask(vk::AccessFlags::TRANSFER_WRITE).dst_access_mask(vk::AccessFlags::HOST_READ)
                .src_queue_family_index(vk::QUEUE_FAMILY_IGNORED).dst_queue_family_index(vk::QUEUE_FAMILY_IGNORED);
            device.cmd_pipeline_barrier(command, vk::PipelineStageFlags::TRANSFER, vk::PipelineStageFlags::HOST, vk::DependencyFlags::empty(), &[], &[read], &[]);
        })
    }
}

fn first_level() -> vk::ImageSubresourceLayers {
    vk::ImageSubresourceLayers { aspect_mask: vk::ImageAspectFlags::COLOR, mip_level: 0, base_array_layer: 0, layer_count: 1 }
}

impl Drop for Vulkan {
    fn drop(&mut self) {
        unsafe {
            let _ = self.device.device_wait_idle();
            self.free_target(&self.target);
            self.meshes.values().for_each(|(_, buffer)| self.free_buffer(buffer));
            self.textures.values().for_each(|(_, shown)| self.free_shown(shown));
            let device = &self.device;
            self.pipelines.iter().for_each(|pipeline| device.destroy_pipeline(*pipeline, None));
            self.samplers.iter().for_each(|sampler| device.destroy_sampler(*sampler, None));
            device.destroy_pipeline_layout(self.layout, None);
            device.destroy_descriptor_set_layout(self.set_layout, None);
            device.destroy_render_pass(self.pass, None);
            device.destroy_fence(self.fence, None);
            device.destroy_command_pool(self.commands, None);
            device.destroy_device(None);
            // The instance is closed after it, with its own field.
            let _ = &self.instance;
        }
    }
}
